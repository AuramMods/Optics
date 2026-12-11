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
    record Binding(int mode, int x, int y, BlissPortalMask.Bounds recorded, Matrix3f toRecorded, RayMap rayMap, float age, Previous previous) {
        boolean held() { return mode >= 2; }
    }

    /** Previous completed image, held in the second atlas until the next refresh. */
    record Previous(BlissPortalMask.Bounds bounds, Matrix3f currentToPrevious, float interval, RayMap motion) {}

    record RayMap(Matrix3f direction, Vector3f offset, Vector3f eyeDelta) {}

    private static final class Image {
        final PortalRefreshClock clock = new PortalRefreshClock();
        final Set<UUID> demand = new HashSet<>(), descendants = new HashSet<>();
        Slot slot;
        long lastSeen, writtenAt;
        boolean pending, valid;
        int depth, updates, holds;
        Matrix3f projection;
        Matrix4f destinationToPixel;
        Vec3d eye;
        boolean depthClip;
        Matrix3f previousProjection;
        Matrix4f previousDestinationToPixel;
        Vec3d previousEye;
        BlissPortalMask.Bounds previousBounds;
        float previousInterval;
        BlissPortalMask.Bounds bounds;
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

    private final Map<UUID, Image> images = new HashMap<>();
    private Slot pool;
    private int texture, keys, previousColor, previousKeys, width, height;
    private Object level;
    private float scale, focal;
    private long generation, frame, nanos;
    private boolean bound, writing;
    private static final boolean PROBE = Boolean.getBoolean("optics.portal.captureProbe");
    private int refreshed, held, presented;

    private final long timelineOrigin = System.nanoTime();
    float displayTime() { return (nanos - timelineOrigin) * 1e-9F; }

    void begin(int width, int height, float scale, Matrix4fc projection) {
        long nextGeneration = ClientPortalViews.captureGeneration();
        var world = Minecraft.getInstance().level;
        if (world != level || nextGeneration != generation || width != this.width || height != this.height
            || scale != this.scale || Math.abs(focal - projection.m11()) > 0.001F) {
            close();
        }
        level = world;
        generation = nextGeneration;
        this.width = width;
        this.height = height;
        this.scale = scale;
        focal = projection.m11();
        frame++;
        nanos = System.nanoTime();
        images.values().removeIf(image -> {
            if (frame - image.lastSeen < 120) return false;
            image.slot.release();
            return true;
        });
        if (images.isEmpty() && texture != 0) releaseAtlas();
    }

    Binding select(BlissPortalMask.View view, BlissPortalTerrain.Destination scene, float jitterX, float jitterY) {
        var sampling = view.quality();
        var geometry = view.uvToPixel();
        var source = view.root().source().id();
        var style = PortalStyleScreen.preview(source, ClientPortalViews.style(source));
        boolean temporal = style.history().enabled();
        if (!temporal && sampling.ratio() >= 1 && Double.isInfinite(sampling.maximumHz())) return null;
        boolean surfaceLock = style.hold() == PortalRenderStyle.Hold.SURFACE_LOCKED && geometry != null;
        if (surfaceLock && Math.abs(geometry.determinant()) < 1e-6F) return null;

        var bounds = view.bounds();
        var id = view.path().key();
        var image = images.get(id);
        if (image != null && (image.slot.w < bounds.width() || image.slot.h < bounds.height())) {
            image.slot.release();
            images.remove(id);
            image = null;
        }
        if (image == null) {
            ensureAtlas();
            Slot slot = pool.claim(aligned(bounds.width()), aligned(bounds.height()));
            if (slot == null) return null;
            image = new Image();
            image.slot = slot;
            images.put(id, image);
        }
        boolean due = image.clock.due(frame, nanos, sampling.ratio(), sampling.maximumHz());
        boolean visibleLastFrame = image.lastSeen == frame - 1;
        image.lastSeen = frame;
        if (image.valid && visibleLastFrame && !due && image.depthClip == scene.depthClip()) {
            held++;
            image.holds++;
            var mapping = geometry == null || image.projection == null ? null
                : image.projection.mul(geometry.invert(new Matrix3f()), new Matrix3f());
            RayMap rays = surfaceLock ? null : rayMap(image.destinationToPixel, image.eye, scene);
            return new Binding(surfaceLock ? 2 : 3, image.slot.x, image.slot.y, image.bounds, mapping, rays,
                (nanos - image.writtenAt) * 1e-9F, previous(image, geometry, scene));
        }
        if (temporal && image.valid && visibleLastFrame && image.depthClip == scene.depthClip()) {
            if (style.history().fadeSeconds() > 0 || style.history().trailHalfLife() > 0) {
                if (previousColor == 0) {
                    previousColor = allocate(GL_RGBA32F);
                    previousKeys = allocate(GL_RGBA32UI);
                }
                copy(texture, previousColor, image);
                copy(keys, previousKeys, image);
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
        image.depth = view.path().depth();
        image.projection = geometry;
        image.eye = scene.eye();
        image.depthClip = scene.depthClip();
        image.destinationToPixel = new Matrix4f().translation(width * (scale + jitterX) * 0.5F, height * (scale + jitterY) * 0.5F, 0)
            .scale(width * scale * 0.5F, height * scale * 0.5F, 1).mul(scene.projection());
        image.pending = true;
        writing = true;
        image.valid = false;
        image.demand.clear();
        image.descendants.clear();
        return new Binding(1, image.slot.x, image.slot.y, bounds, null, null, 0, previous(image, geometry, scene));
    }

    private static void copy(int source, int dest, Image image) {
        var s = image.slot;
        glCopyImageSubData(source, GL_TEXTURE_2D, 0, s.x, s.y, 0, dest, GL_TEXTURE_2D, 0, s.x, s.y, 0,
            image.bounds.width(), image.bounds.height(), 1);
    }

    private static Previous previous(Image image, Matrix3f current, BlissPortalTerrain.Destination scene) {
        if (image.previousBounds == null) return null;
        var map = current != null && image.previousProjection != null && Math.abs(current.determinant()) > 1e-6f
            ? image.previousProjection.mul(current.invert(new Matrix3f()), new Matrix3f()) : new Matrix3f();
        return new Previous(image.previousBounds, map, image.previousInterval, rayMap(image.previousDestinationToPixel, image.previousEye, scene));
    }

    private static RayMap rayMap(Matrix4f recorded, Vec3d eye, BlissPortalTerrain.Destination scene) {
        var delta = scene.eye().subtract(eye);
        var offset = recorded.transform(new Vector4f((float) delta.x(), (float) delta.y(), (float) delta.z(), 1));
        var deltaSource = scene.sourceRotation().transform(new Vector3f((float) delta.x(), (float) delta.y(), (float) delta.z()));
        var direction = new Matrix3f(recorded.m00(), recorded.m01(), recorded.m03(), recorded.m10(), recorded.m11(),
            recorded.m13(), recorded.m20(), recorded.m21(), recorded.m23()).mul(scene.sourceRotation().transpose(new Matrix3f()));
        return new RayMap(direction, new Vector3f(offset.x, offset.y, offset.w), deltaSource);
    }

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
            if (ancestor != null && ancestor.pending) ancestor.descendants.addAll(image.descendants);
        }
        voxy.keepResident(view.path().key(), renderFrame);
    }

    void track(BlissPortalMask.View view, Set<UUID> requested) {
        for (var path = view.path(); path != null; path = path.parent()) {
            var image = images.get(path.key());
            if (image == null || !image.pending) continue;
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
                image.clock.publish(frame);
                image.writtenAt = nanos;
                image.valid = true;
                refreshed++;
                image.updates++;
            }
        }
        bound = writing = false;
        if (PROBE && ++presented % 120 == 0) {
            com.mojang.logging.LogUtils.getLogger().info("Optics frame cache presentations={} refreshed={} held={} bytes={}",
                presented, refreshed, held, (long) pool.w * pool.h * (previousColor == 0 ? 32 : 64));
            images.forEach((id, image) -> {
                com.mojang.logging.LogUtils.getLogger().info("Optics cached path={} depth={} refreshed={} held={} presentations=120",
                    id, image.depth, image.updates, image.holds);
                image.updates = image.holds = 0;
            });
        }
    }

    private static int aligned(int n) { return (n + 31) & ~31; }

    private void ensureAtlas() {
        if (texture != 0) return;
        int max = glGetInteger(GL_MAX_TEXTURE_SIZE);
        pool = new Slot(0, 0, Math.min(max, aligned(width)), Math.min(max, aligned(height)), null);
        texture = allocate(GL_RGBA32F);
        keys = allocate(GL_RGBA32UI);
    }

    private int allocate(int format) {
        int name = glCreateTextures(GL_TEXTURE_2D);
        glTextureStorage2D(name, 1, format, pool.w, pool.h);
        glTextureParameteri(name, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTextureParameteri(name, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        return name;
    }

    private void releaseAtlas() {
        glDeleteTextures(texture);
        glDeleteTextures(keys);
        glDeleteTextures(previousColor);
        glDeleteTextures(previousKeys);
        texture = keys = previousColor = previousKeys = 0;
        pool = null;
    }

    @Override public void close() {
        images.clear();
        releaseAtlas();
        level = null;
        bound = writing = false;
    }
}
