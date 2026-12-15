package art.arcane.portalforge;

import art.arcane.optics.render.PortalRefreshClock;
import art.arcane.portalforge.api.PortalRenderStyle;
import net.minecraft.client.Minecraft;
import org.joml.Matrix3f;
import org.joml.Matrix4fc;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import art.arcane.optics.math.Vec3d;
import org.lwjgl.system.MemoryStack;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.lwjgl.opengl.GL45C.*;

/** Cropped HDR images in original internal pixels. Only composite writes radiance, before source fog. */
final class PortalFrameCache implements AutoCloseable {
    record Binding(int mode, int x, int y, BlissPortalMask.Bounds recorded, Matrix3f toRecorded, RayMap rayMap, float age, Previous previous, Matrix4f recordedVolume) {
        boolean held() { return mode >= 2; }
    }

    /** Previous completed image, held in the second atlas until the next refresh. */
    record Previous(BlissPortalMask.Bounds bounds, Matrix3f currentToPrevious, float interval, RayMap motion) {}

    record RayMap(Matrix3f direction, Vector3f offset, Vector3f eyeDelta) {}

    private static final class Image {
        Schedule schedule = new Schedule();
        final Set<UUID> demand = new HashSet<>(), descendants = new HashSet<>();
        final Map<UUID, PortalViews.Root> dependencies = new HashMap<>();
        Slot slot;
        long lastSeen, writtenAt, writtenFrame;
        boolean pending, valid, refresh;
        int depth, updates, holds;
        long priorWrite;
        double averageInterval;
        Matrix3f projection;
        Matrix4f volumeToPixel;
        Matrix4f destinationToPixel;
        Vec3d eye;
        boolean depthClip;
        Matrix3f previousProjection;
        Matrix4f previousDestinationToPixel;
        Vec3d previousEye;
        BlissPortalMask.Bounds previousBounds;
        float previousInterval;
        BlissPortalMask.Bounds bounds;
        float edgeTime;

        boolean fits(BlissPortalMask.Bounds requested) {
            return slot != null && slot.w >= requested.width() && slot.h >= requested.height();
        }

        boolean canHold(BlissPortalMask.View view, long frame, long nanos) {
            var sampling = view.quality();
            boolean due = schedule.clock.due(frame, nanos, sampling.ratio(), sampling.maximumHz());
            return !due && valid && lastSeen == frame - 1 && (view.root().cameraBlock() != null || fits(view.bounds()));
        }
    }

    /** Split empty rectangles only on allocation. Empty siblings coalesce on release. */
    private static final class Slot {
        final int x, y, w, h;
        Slot parent, a, b;
        boolean used;
        Slot(int x, int y, int w, int h, Slot parent) {
            this.x = x; this.y = y; this.w = w; this.h = h; this.parent = parent;
        }
        Slot claim(int width, int height) {
            if (used || width > w || height > h) return null;
            if (a != null) {
                Slot found = a.claim(width, height);
                return found != null ? found : b.claim(width, height);
            }
            if (width == w && height == h) {
                used = true;
                return this;
            }
            if (w - width > h - height) {
                a = new Slot(x, y, width, h, this);
                b = new Slot(x + width, y, w - width, h, this);
            } else {
                a = new Slot(x, y, w, height, this);
                b = new Slot(x, y + height, w, h - height, this);
            }
            return a.claim(width, height);
        }
        void release() {
            used = false;
            for (Slot p = parent; p != null && p.a.empty() && p.b.empty(); p = p.parent) {
                p.a = p.b = null;
            }
        }
        boolean empty() { return !used && a == null; }
    }

    // Packet consumers and rendering both run on the Minecraft client thread. Only resident atlases subscribe.
    private static final Set<PortalFrameCache> resident = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    static void invalidateSource(UUID source) {
        invalidateViews(link -> link.source().id().equals(source));
    }

    static void invalidateViews(java.util.function.Predicate<PortalViews.Root> changed) {
        for (var cache : resident) for (var image : cache.images.values()) {
            if (image.dependencies.values().stream().anyMatch(changed)) {
                image.valid = image.pending = false;
                image.previousBounds = null;
            }
        }
    }

    static void refreshViews(java.util.function.Predicate<PortalViews.Root> changed) {
        for (var cache : resident) for (var image : cache.images.values()) {
            if (image.dependencies.values().stream().anyMatch(changed)) image.refresh = true;
        }
    }

    static void refreshPath(UUID path) {
        for (var cache : resident) for (var entry : cache.images.entrySet()) {
            if (entry.getKey().equals(path) || entry.getValue().descendants.contains(path)) entry.getValue().refresh = true;
        }
    }

    static int idleLimit(long bytes) {
        return bytes > (64L << 20) ? 12 : 120;
    }

    private static final class Schedule {
        final PortalRefreshClock clock = new PortalRefreshClock();
        long seen, published = -1;
    }
    private final Map<UUID,Schedule> mirrorSchedules = new HashMap<>();
    private final Map<UUID, Image> images = new HashMap<>();
    private Slot pool;
    private int texture, keys, volumeFaces, previousColor, previousKeys, width, height;
    private int copyRead, copyDraw;
    private Object level;
    private float scale, focal, frameTime;
    private int maxNestedProjections;
    private long generation, frame, nanos;
    private boolean bound, writing;
    private static final boolean PROBE = Boolean.getBoolean("optics.portal.captureProbe");
    private int refreshed, held, presented;

    private final long timelineOrigin = System.nanoTime();
    float displayTime() { return (nanos - timelineOrigin) * 1e-9F; }

    void begin(int width, int height, float scale, Matrix4fc projection, float time) {
        long nextGeneration = ClientPortalViews.captureGeneration();
        var world = Minecraft.getInstance().level;
        int nesting = OpticsPortals.MAX_NESTED_PROJECTIONS.get();
        if (world != level || nextGeneration != generation || nesting != maxNestedProjections || width != this.width || height != this.height
            || scale != this.scale) {
            close();
        }
        boolean lensChanged = Math.abs(focal - projection.m11()) > 0.001F;
        maxNestedProjections = nesting;
        level = world;
        generation = nextGeneration;
        this.width = width;
        this.height = height;
        this.scale = scale;
        focal = projection.m11();
        frameTime = time;
        frame++;
        nanos = System.nanoTime();
        long bytes = pool == null ? 0 : (long) pool.w * pool.h * bytesPerTexel();
        PortalLoadTrace.add(PortalLoadTrace.Field.residentBytes, bytes);
        images.values().removeIf(image -> {
            if (lensChanged || image.refresh) {
                image.valid = image.pending = image.refresh = false;
                image.previousBounds = null;
            }
            if (frame - image.lastSeen < idleLimit(bytes)) return false;
            image.slot.release();
            return true;
        });
        mirrorSchedules.values().removeIf(s -> frame - s.seen >= 120);
        if (images.isEmpty() && texture != 0) releaseAtlas();
    }

    float edgeTime(BlissPortalMask.View view) {
        if (view.id() == 0 || view.aperture().amplitude() == 0) return frameTime;
        if (ClientShips.dynamic(view.root())) return frameTime;
        var image = images.get(view.path().key());
        return image != null && image.canHold(view, frame, nanos) ? image.edgeTime : frameTime;
    }

    Binding select(BlissPortalMask.View view, BlissPortalTerrain.Destination scene, float jitterX, float jitterY) {
        if (ClientShips.dynamic(view.root())) return null;
        var sampling = view.quality();
        var source = view.root().source().id();
        var style = PortalStyleScreen.preview(source, ClientPortalViews.style(source));
        boolean limited = sampling.ratio() < 1 || Double.isFinite(sampling.maximumHz());
        var history = style.history().resolved(style, limited);
        boolean temporal = history.enabled();
        if (!temporal && sampling.ratio() >= 1 && Double.isInfinite(sampling.maximumHz())) return null;
        // A fixed lens has no parallax. Both hold modes replay the recorded pixel
        // for the same optical ray, including sky and each face of a spatial display.
        boolean camera = view.root().cameraBlock() != null;
        var cameraPixels = camera ? destinationToPixel(scene, jitterX, jitterY) : null;
        var geometry = camera ? projectedDirections(cameraPixels) : view.uvToPixel();
        boolean surfaceLock = camera || style.hold() == PortalRenderStyle.Hold.SURFACE_LOCKED && (geometry != null || view.volumeToPixel() != null);
        if (surfaceLock && geometry != null && Math.abs(geometry.determinant()) < 1e-6F) return null;

        var bounds = view.bounds();
        var id = view.path().key();
        var image = images.get(id);
        if (image == null) image = new Image();
        if (view.root().workshop() != null && view.root().workshop().facet() != null)
            image.schedule = mirrorSchedules.computeIfAbsent(source, ignored -> new Schedule());
        image.schedule.seen = frame;
        boolean hold = image.canHold(view, frame, nanos);
        boolean visibleLastFrame = image.lastSeen == frame - 1;
        image.lastSeen = frame;
        if (hold && image.depthClip == scene.depthClip()) {
            held++;
            image.holds++;
            var mapping = geometry == null || image.projection == null ? null
                : image.projection.mul(geometry.invert(new Matrix3f()), new Matrix3f());
            RayMap rays = surfaceLock ? null : rayMap(image.destinationToPixel, image.eye, scene);
            return new Binding(surfaceLock ? 2 : 3, image.slot.x, image.slot.y, image.bounds, mapping, rays,
                (nanos - image.writtenAt) * 1e-9F, previous(image, geometry, scene), image.volumeToPixel);
        }
        // Approaching a camera screen magnifies the saved image until its next exposure.
        // Only a new write needs storage sized for the current presentation.
        if (!image.fits(bounds)) {
            if (image.slot != null) {
                images.remove(id);
                image.slot.release();
                image.valid = false;
            }
            image.slot = claim(aligned(bounds.width()), aligned(bounds.height()));
            if (image.slot == null) return null;
            images.put(id, image);
        }
        if (surfaceLock && !camera && view.volumeToPixel() != null && volumeFaces == 0
            && !PortalFrameBudget.FRAME.run(PortalFrameBudget.Work.CAPTURE, () -> volumeFaces = allocate(GL_R32UI))) return null;
        boolean heldBetweenUpdates = frame - image.writtenFrame > 1;
        if (temporal && (!style.history().automatic() || heldBetweenUpdates)
            && image.valid && visibleLastFrame && image.depthClip == scene.depthClip()) {
            if (history.fadeSeconds() > 0 || history.trailHalfLife() > 0) {
                if (previousColor == 0 && !PortalFrameBudget.FRAME.run(PortalFrameBudget.Work.CAPTURE, () -> {
                    previousColor = allocate(GL_RGBA32F);
                    previousKeys = allocate(GL_RGBA32UI);
                })) return null;
                copy(texture, previousColor, image.slot.x, image.slot.y, image.bounds.width(), image.bounds.height());
                copy(keys, previousKeys, image.slot.x, image.slot.y, image.bounds.width(), image.bounds.height());
            }
            image.previousBounds = image.bounds;
            image.previousProjection = image.projection;
            image.previousDestinationToPixel = image.destinationToPixel;
            image.previousEye = image.eye;
            image.previousInterval = (nanos - image.writtenAt) * 1e-9F;
        } else image.previousBounds = null;
        // Prevent stale foreground holes when this rectangle is reused.
        try (var stack = MemoryStack.stackPush()) {
            int unpack = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
            glClearTexSubImage(texture, 0, image.slot.x, image.slot.y, 0, bounds.width(), bounds.height(), 1,
                GL_RGBA, GL_FLOAT, stack.callocFloat(4));
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, unpack);
        }
        image.bounds = bounds;
        if (!hold) image.edgeTime = frameTime;
        image.depth = view.path().depth();
        image.projection = geometry;
        image.volumeToPixel = view.volumeToPixel();
        image.eye = scene.eye();
        image.depthClip = scene.depthClip();
        image.destinationToPixel = camera ? cameraPixels : destinationToPixel(scene, jitterX, jitterY);
        image.writtenFrame = frame;
        image.pending = true;
        writing = true;
        image.valid = false;
        image.demand.clear();
        image.dependencies.clear();
        image.dependencies.put(source, view.root());
        image.descendants.clear();
        return new Binding(1, image.slot.x, image.slot.y, bounds, null, null, 0, previous(image, geometry, scene), image.volumeToPixel);
    }

    private void copy(int source, int target, int x, int y, int w, int h) {
        if (copyRead == 0) {
            copyRead = glCreateFramebuffers();
            copyDraw = glCreateFramebuffers();
        }
        glNamedFramebufferTexture(copyRead, GL_COLOR_ATTACHMENT0, source, 0);
        glNamedFramebufferTexture(copyDraw, GL_COLOR_ATTACHMENT0, target, 0);
        // The terrain pass scissors each display. Atlas copies must include the entire recorded rectangle.
        boolean scissor = glIsEnabled(GL_SCISSOR_TEST);
        if (scissor) glDisable(GL_SCISSOR_TEST);
        try {
            glMemoryBarrier(GL_FRAMEBUFFER_BARRIER_BIT);
            glBlitNamedFramebuffer(copyRead, copyDraw, x, y, x + w, y + h, x, y, x + w, y + h, GL_COLOR_BUFFER_BIT, GL_NEAREST);
        } finally {
            if (scissor) glEnable(GL_SCISSOR_TEST);
            glNamedFramebufferTexture(copyRead, GL_COLOR_ATTACHMENT0, 0, 0);
            glNamedFramebufferTexture(copyDraw, GL_COLOR_ATTACHMENT0, 0, 0);
        }
    }

    private static Previous previous(Image image, Matrix3f current, BlissPortalTerrain.Destination scene) {
        if (image.previousBounds == null) return null;
        var map = current != null && image.previousProjection != null && Math.abs(current.determinant()) > 1e-6f
            ? image.previousProjection.mul(current.invert(new Matrix3f()), new Matrix3f()) : new Matrix3f();
        return new Previous(image.previousBounds, map, image.previousInterval, rayMap(image.previousDestinationToPixel, image.previousEye, scene));
    }

    private Matrix4f destinationToPixel(BlissPortalTerrain.Destination scene, float jitterX, float jitterY) {
        return new Matrix4f().translation(width * (scale + jitterX) * 0.5F, height * (scale + jitterY) * 0.5F, 0)
            .scale(width * scale * 0.5F, height * scale * 0.5F, 1).mul(scene.projection());
    }

    private static Matrix3f projectedDirections(Matrix4f m) {
        return new Matrix3f(m.m00(), m.m01(), m.m03(), m.m10(), m.m11(), m.m13(), m.m20(), m.m21(), m.m23());
    }

    private static RayMap rayMap(Matrix4f recorded, Vec3d eye, BlissPortalTerrain.Destination scene) {
        var delta = scene.eye().subtract(eye);
        var offset = recorded.transform(new Vector4f((float) delta.x(), (float) delta.y(), (float) delta.z(), 1));
        var deltaSource = scene.rasterBasis().transform(new Vector3f((float) delta.x(), (float) delta.y(), (float) delta.z()));
        var direction = projectedDirections(recorded).mul(scene.rasterBasis().invert(new Matrix3f()));
        return new RayMap(direction, new Vector3f(offset.x, offset.y, offset.w), deltaSource);
    }

    double refreshHz(UUID path) {
        var image = images.get(path);
        return image == null || image.averageInterval == 0 ? 0 : 1.0 / image.averageInterval;
    }

    long allocatedBytes(UUID path) {
        var image = images.get(path);
        return image == null ? 0 : (long) image.slot.w * image.slot.h * bytesPerTexel();
    }

    private int bytesPerTexel() {
        return 32 + (previousColor == 0 ? 0 : 32) + (volumeFaces == 0 ? 0 : 4);
    }

    int volumeFaces() { return volumeFaces; }
    int keys() { return keys; }
    int previousColor() { return previousColor; }
    int previousKeys() { return previousKeys; }

    void retain(BlissPortalMask mask, BlissPortalMask.View view, Set<UUID> demand, VoxyPortalTerrain voxy, int renderFrame) {
        var image = images.get(view.path().key());
        for (var source : image.demand) {
            if (demand.size() >= PortalGraph.MAX_DEMAND) break;
            demand.add(source);
        }
        for (UUID id : image.descendants) {
            mask.retainDescendant(id);
            voxy.keepResident(id, renderFrame);
            var child = images.get(id);
            if (child != null) child.lastSeen = frame;
        }
        track(view, image.demand);
        for (var path = view.path().parent(); path != null; path = path.parent()) {
            var ancestor = images.get(path.key());
            if (ancestor != null && ancestor.pending) {
                ancestor.descendants.addAll(image.descendants);
                ancestor.dependencies.putAll(image.dependencies);
            }
        }
        voxy.keepResident(view.path().key(), renderFrame);
    }

    void track(BlissPortalMask.View view, Set<UUID> requested) {
        if (images.isEmpty()) return;
        for (var path = view.path(); path != null; path = path.parent()) {
            var image = images.get(path.key());
            if (image == null || !image.pending) continue;
            image.dependencies.put(view.root().source().id(), view.root());
            image.demand.addAll(requested);
            if (path != view.path()) image.descendants.add(view.path().key());
        }
    }

    int bindImage() {
        bound = true;
        return texture;
    }

    void publish() {
        if (texture == 0) return;
        if (bound && writing) glMemoryBarrier(GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL_TEXTURE_UPDATE_BARRIER_BIT);
        for (var image : images.values()) {
            if (!image.pending) continue;
            image.pending = false;
            if (bound) {
                if (image.schedule.published != frame) {
                    image.schedule.clock.publish(frame);
                    image.schedule.published = frame;
                }
                if (image.priorWrite != 0) {
                    double interval = (nanos - image.priorWrite) * 1e-9;
                    image.averageInterval = image.averageInterval == 0 ? interval : 0.8 * image.averageInterval + 0.2 * interval;
                }
                image.priorWrite = image.writtenAt = nanos;
                image.valid = true;
                refreshed++;
                image.updates++;
            }
        }
        bound = writing = false;
        if (PROBE && ++presented % 120 == 0) {
            com.mojang.logging.LogUtils.getLogger().info("Optics frame cache presentations={} refreshed={} held={} bytes={}",
                presented, refreshed, held, (long) pool.w * pool.h * bytesPerTexel());
            images.forEach((id, image) -> {
                com.mojang.logging.LogUtils.getLogger().info("Optics cached path={} depth={} refreshed={} held={} presentations=120",
                    id, image.depth, image.updates, image.holds);
                image.updates = image.holds = 0;
            });
        }
    }

    private static int aligned(int n) { return (n + 31) & ~31; }

    private Slot claim(int w, int h) {
        if (pool != null) {
            Slot available = pool.claim(w, h);
            if (available != null) return available;
            images.values().removeIf(image -> {
                if (image.lastSeen >= frame - 1) return false;
                image.slot.release();
                return true;
            });
            available = pool.claim(w, h);
            if (available != null) return available;
        }
        if (!PortalFrameBudget.FRAME.take(PortalFrameBudget.Work.CAPTURE, 0)) return null;
        try {
            return expand(w, h);
        } finally {
            PortalFrameBudget.FRAME.finish();
        }
    }

    private Slot expand(int w, int h) {
        if (pool != null && pool.empty()) releaseAtlas();
        if (pool == null) {
            pool = new Slot(0, 0, w, h, null);
            texture = allocate(GL_RGBA32F);
            keys = allocate(GL_RGBA32UI);
            resident.add(this);
            return pool.claim(w, h);
        }
        int limit = glGetInteger(GL_MAX_TEXTURE_SIZE);
        int maxWidth = Math.min(limit, aligned(width));
        int maxHeight = Math.min(limit, 2 * aligned(height));
        if (w > maxWidth || h > maxHeight) return null;
        // Extend one axis first so the second can add a continuous strip large enough for the request.
        int nextWidth = Math.min(maxWidth, Math.max(w, Math.max(pool.w * 2, pool.w + w)));
        int nextHeight = Math.min(maxHeight, Math.max(h, Math.max(pool.h * 2, pool.h + h)));
        boolean addRight = h <= pool.h && nextWidth - pool.w >= w;
        boolean addAbove = nextHeight - pool.h >= h;
        if (addRight && (!addAbove || (long) (nextWidth - pool.w) * pool.h <= (long) (nextHeight - pool.h) * Math.max(w, pool.w))) {
            grow(nextWidth, pool.h, false);
        } else if (addAbove) {
            grow(Math.max(w, pool.w), nextHeight, false);
        } else if (nextWidth - pool.w >= w) {
            grow(nextWidth, Math.max(h, pool.h), true);
        } else {
            return null;
        }
        return pool.claim(w, h);
    }

    private void grow(int w, int h, boolean heightFirst) {
        var old = pool;
        if (heightFirst) extendHeight(h);
        if (w > pool.w) {
            var extended = new Slot(0, 0, w, pool.h, null);
            extended.a = pool;
            extended.b = new Slot(pool.w, 0, w - pool.w, pool.h, extended);
            pool.parent = extended;
            pool = extended;
        }
        if (h > pool.h) extendHeight(h);
        glMemoryBarrier(GL_TEXTURE_UPDATE_BARRIER_BIT);
        texture = growTexture(texture, GL_RGBA32F, old);
        keys = growTexture(keys, GL_RGBA32UI, old);
        if (volumeFaces != 0) volumeFaces = growTexture(volumeFaces, GL_R32UI, old);
        if (previousColor != 0) {
            previousColor = growTexture(previousColor, GL_RGBA32F, old);
            previousKeys = growTexture(previousKeys, GL_RGBA32UI, old);
        }
    }

    private void extendHeight(int height) {
        var extended = new Slot(0, 0, pool.w, height, null);
        extended.a = pool;
        extended.b = new Slot(0, pool.h, pool.w, height - pool.h, extended);
        pool.parent = extended;
        pool = extended;
    }

    private int growTexture(int current, int format, Slot old) {
        int next = allocate(format);
        copy(current, next, 0, 0, old.w, old.h);
        glDeleteTextures(current);
        return next;
    }

    private int allocate(int format) {
        int name = glCreateTextures(GL_TEXTURE_2D);
        glTextureStorage2D(name, 1, format, pool.w, pool.h);
        PortalLoadTrace.add(PortalLoadTrace.Field.storage, (long) pool.w * pool.h * (format == GL_R32UI ? 4 : 16));
        glTextureParameteri(name, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTextureParameteri(name, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        return name;
    }

    private void releaseAtlas() {
        if (PROBE && pool != null) com.mojang.logging.LogUtils.getLogger().info(
            "Optics released HDR atlas bytes={} frame={}", (long) pool.w * pool.h * bytesPerTexel(), frame);
        resident.remove(this);
        glDeleteTextures(texture);
        glDeleteTextures(keys);
        glDeleteTextures(volumeFaces);
        glDeleteTextures(previousColor);
        glDeleteTextures(previousKeys);
        texture = keys = volumeFaces = previousColor = previousKeys = 0;
        pool = null;
    }

    @Override public void close() {
        glDeleteFramebuffers(copyRead);
        glDeleteFramebuffers(copyDraw);
        copyRead = copyDraw = 0;
        images.clear();
        mirrorSchedules.clear();
        releaseAtlas();
        level = null;
        bound = writing = false;
    }
}
