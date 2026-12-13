package art.arcane.portalforge;

import art.arcane.optics.stream.EnvironmentState;
import art.arcane.portalforge.api.PortalRenderStyle;
import art.arcane.portalforge.mixin.BlissShaderPackDimensions;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.shaderpack.materialmap.NamespacedId;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector3f;
import org.joml.Matrix3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static org.lwjgl.opengl.GL33C.*;

/** Small per-view lighting table for the main Bliss lighting and translucent passes. */
public final class BlissPortalLighting implements AutoCloseable {
    private static final int COLUMNS = 37 + PortalProjectionSamples.COLUMNS + 4;
    private static final int INITIAL_ROWS = PortalViews.MAX_ROOTS + 1;
    private static final int MIDNIGHT_ATMOSPHERE = 1;
    private static final EnvironmentState.Color BLACK = new EnvironmentState.Color(0, 0, 0);
    private static final Vector4f EMPTY_BOUNDS = new Vector4f(0, 0, -1, -1);
    private static BlissPortalLighting active;
    private static BlissPortalLighting rendering;
    final PortalFrameCache cache = new PortalFrameCache();
    private PortalFrameCache.Binding[] bindings = new PortalFrameCache.Binding[INITIAL_ROWS];

    public static int captureVolumeFaces() { return active == null ? 0 : active.cache.volumeFaces(); }
    public static int captureTexture() { return active == null ? 0 : active.cache.bindImage(); }
    public static int captureKeys() { return active == null ? 0 : active.cache.keys(); }
    public static int previousCaptureColor() { return active == null ? 0 : active.cache.previousColor(); }
    public static int previousCaptureKeys() { return active == null ? 0 : active.cache.previousKeys(); }
    private static final boolean CAPTURE_TRAFFIC = Boolean.getBoolean("optics.portal.captureTrafficProbe");
    private int lightingCounts;
    private int measuredFrames;

    public static int lightingProbeImage() {
        if (active == null) return 0;
        if (active.lightingCounts == 0) {
            active.lightingCounts = org.lwjgl.opengl.GL45C.glCreateTextures(GL_TEXTURE_2D);
            org.lwjgl.opengl.GL45C.glTextureStorage2D(active.lightingCounts, 1, GL_R32UI, CAPTURE_TRAFFIC ? 7 : 3, 1);
            active.clearLightingCounts();
        }
        return active.lightingCounts;
    }

    private void clearLightingCounts() {
        org.lwjgl.opengl.GL44C.glClearTexImage(lightingCounts, 0, GL_RED_INTEGER, GL_UNSIGNED_INT, (java.nio.IntBuffer) null);
    }

    public void finishCaptures() {
        cache.publish();
        if (lightingCounts != 0 && active == this && ++measuredFrames % 60 == 0) {
            org.lwjgl.opengl.GL42C.glMemoryBarrier(org.lwjgl.opengl.GL42C.GL_TEXTURE_UPDATE_BARRIER_BIT);
            int pack = glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING);
            glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
            try (var stack = MemoryStack.stackPush()) {
                var counts = stack.mallocInt(CAPTURE_TRAFFIC ? 7 : 3);
                org.lwjgl.opengl.GL45C.glGetTextureImage(lightingCounts, 0, GL_RED_INTEGER, GL_UNSIGNED_INT, counts);
                com.mojang.logging.LogUtils.getLogger().info("Optics lighting samples shaded={} reconstructed={} held={} frames=60 gl={}",
                    counts.get(0), counts.get(1), counts.get(2), glGetError());
                if (CAPTURE_TRAFFIC) {
                    long read = 16L * Integer.toUnsignedLong(counts.get(3)) + 4L * Integer.toUnsignedLong(counts.get(4));
                    long written = 16L * Integer.toUnsignedLong(counts.get(5)) + 4L * Integer.toUnsignedLong(counts.get(6));
                    com.mojang.logging.LogUtils.getLogger().info("Optics HDR image traffic readBytes={} writtenBytes={} frames=60", read, written);
                }
                clearLightingCounts();
            } finally {
                glBindBuffer(GL_PIXEL_PACK_BUFFER, pack);
            }
        }
    }
    void capture(int id, PortalFrameCache.Binding binding) {
        reserve(id);
        bindings[id] = binding;
    }

    private void reserve(int id) {
        if (id < current.length) return;
        int size = Math.min(Integer.highestOneBit(id) * 2, glGetInteger(GL_MAX_TEXTURE_SIZE));
        current = Arrays.copyOf(current,size);
        bindings = Arrays.copyOf(bindings,size);
    }

    private Context[] current = new Context[INITIAL_ROWS];
    private final ContextTable[] tables = {new ContextTable(), new ContextTable()};
    private final Map<ResourceLocation, Integer> atmospheres = new HashMap<>();
    private Frame published;
    private Frame previous;
    private Layout layout;
    private int entryDepth;
    private int emptyOwnerTexture;
    private int lodDistance;
    private int lodStamp;
    private int translucentOpticalDepth;
    private int translucentScattering;
    private int shadowAtlas;
    private int motionShadowAtlas;
    private int motionShadowTiles;
    private int lightVolume;
    private int rfVolume;
    private int vaporVolume;
    private int weatherAtlas;

    public void beginFrame() {
        Arrays.fill(bindings, null);
        previous = active == this ? published : null;
        published = null;
        active = null;
        rendering = this;
        lodDistance = lodStamp = 0;
        translucentOpticalDepth = translucentScattering = 0;
        shadowAtlas = 0;
        motionShadowAtlas = 0;
        motionShadowTiles = 0;
        lightVolume = rfVolume = vaporVolume = 0;
        weatherAtlas = 0;
    }

    public void viewport(int width, int height, float scale, boolean temporal) {
        layout = new Layout(width, height, scale);
        if (previous != null && (!temporal || !previous.layout().equals(layout))) previous = null;
    }

    public void validatePreviousMask(BlissPortalMask mask) {
        if (previous != null && !mask.ownsTexture(previous.owners())) previous = null;
    }

    void voxyDistances(int texture, int stamp) {
        lodDistance = texture;
        lodStamp = stamp;
    }

    public static int lodDistanceTexture() {
        return active == null ? 0 : active.lodDistance;
    }

    public static int lodDistanceStamp() {
        return active == null ? 0 : active.lodStamp;
    }

    void translucentLayers(int opticalDepth, int scattering) {
        translucentOpticalDepth = opticalDepth;
        translucentScattering = scattering;
    }

    public static int translucentOpticalDepth() {
        return active == null ? 0 : active.translucentOpticalDepth;
    }

    public static int translucentScattering() {
        return active == null ? 0 : active.translucentScattering;
    }

    public static boolean hasTranslucentLayers() {
        return translucentOpticalDepth() != 0;
    }

    void shadowAtlases(PortalShadowAtlas.Frame atlas) {
        shadowAtlas = atlas.terrain();
        motionShadowAtlas = atlas.motion();
        motionShadowTiles = atlas.motionTiles();
    }

    public static int shadowAtlasTexture() {
        return active == null ? 0 : active.shadowAtlas;
    }

    public static int motionShadowAtlasTexture() {
        return active == null ? 0 : active.motionShadowAtlas;
    }

    public static int motionShadowTiles() {
        return active == null ? 0 : active.motionShadowTiles;
    }

    void lightVolumes(int blockLight, int rfLight, int vapor) {
        lightVolume = blockLight;
        rfVolume = rfLight != 0 && Arrays.stream(current).anyMatch(context -> context != null && context.rf() != null)
            ? rfLight : 0;
        vaporVolume = vapor != 0 && Arrays.stream(current).anyMatch(context -> context != null && context.vapor() != null)
            ? vapor : 0;
    }

    public static int lightVolumeTexture() {
        return active == null ? 0 : active.lightVolume;
    }

    public static int rfVolumeTexture() {
        return active == null ? 0 : active.rfVolume;
    }

    public static boolean hasRfVolume() {
        return rfVolumeTexture() != 0;
    }

    public static int vaporVolumeTexture() {
        return active == null ? 0 : active.vaporVolume;
    }

    public static boolean hasVaporVolume() {
        return vaporVolumeTexture() != 0;
    }

    void weatherAtlas(int texture) {
        weatherAtlas = texture;
    }

    public static int weatherAtlasTexture() {
        return active == null ? 0 : active.weatherAtlas;
    }

    void ready(BlissPortalMask.View candidate, BlissPortalTerrain.Destination path, EnvironmentState state,
               PortalShadowAtlas.Sample shadow, PortalLightVolume.Sample lights, PortalRfLighting.Sample rf,
               PortalVaporLighting.Sample vapor, Vector4f weather) {
        var dimension = candidate.root().target().opening().dimension();
        boolean sharesSky = dimension.equals(Minecraft.getInstance().level.dimension().location());
        float angle = state.sky().sunAngle();
        float sunElevation = (float) Math.cos(angle);
        var sun = path.sourceRotation().transform(new Vector3f(-(float) Math.sin(angle), sunElevation, 0.0F));
        var source = candidate.root().source().id();
        var style = ClientPortalViews.style(source);
        double tick = ClientPortalViews.animationTime();
        float instability = style.instability().map(signal -> signal.at(tick)).orElse(0F);
        var visibleStyle = PortalStyleScreen.preview(source, style);
        int kind = candidate.root().mirror() ? 2 : candidate.root().volume() != null ? 3 : 1;
        var parent = current[candidate.parentId()];
        var samples = PortalProjectionSamples.of(candidate, visibleStyle, bindings[candidate.id()], cache.displayTime(),
            parent == null ? null : parent.samples());
        var eye = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        var eyeOffset = new Vector3f((float) (path.eye().x() - eye.x), (float) (path.eye().y() - eye.y),
            (float) (path.eye().z() - eye.z));
        boolean camera = candidate.root().cameraBlock() != null;
        int cameraScreen = parent != null && parent.cameraScreen() != 0 ? parent.cameraScreen() : camera ? candidate.id() : 0;
        // Geometry has a screen homography, whereas lighting normals use a rigid rotation.
        var rayCorrection = cameraScreen == 0 ? null
            : path.sourceRotation().mul(path.rasterBasis().invert(new Matrix3f()), new Matrix3f());
        current[candidate.id()] = new Context(state.fog().color(), state.fog().end(), state.sky().color(),
            state.lighting().skyFactor(), sun, state.dimension().hasSkyLight(), state.world().ambientLight(),
            path.sourceToDestinationScale(), state.sky().rain(), state.lighting().blockTint(), state.fog().start(), false,
            candidate.path().key(), sunElevation, shadow, candidate.parentId(), candidate.entryPlane(),
            atmospheres.computeIfAbsent(dimension, BlissPortalLighting::atmosphere),
            path.sourceRotation(), sharesSky, lights, rf, vapor, weather, visibleStyle.grade(),
            (float) candidate.footprint().coverage(), instability, kind, bindings[candidate.id()], samples, eyeOffset, rayCorrection, cameraScreen, camera);
    }

    private static int atmosphere(ResourceLocation dimension) {
        var pack = Iris.getCurrentPack().orElseThrow();
        if ((Object) pack instanceof BlissShaderPackDimensions access) {
            var overrides = access.optics$dimensionMap();
            var id = new NamespacedId(dimension.getNamespace(), dimension.getPath());
            var family = overrides.getOrDefault(id, overrides.get(new NamespacedId("*", "*")));
            if ("world_midnight".equals(family)) return MIDNIGHT_ATMOSPHERE;
        }
        return 0;
    }

    record Effective(double coverage, int width, int height, double density, double ratio, double hz,
                     boolean held, float age, long bytes, int depth, String mode) {}

    static Effective effective(UUID source) {
        if (active == null || active.published == null) return null;
        var mask = active.published.mask();
        BlissPortalMask.View largest = null;
        for (var view : mask.views()) {
            if (view.root().source().id().equals(source) && mask.recentlyVisible(view.path().key())
                && (largest == null || mask.qualityCoverage(view) > mask.qualityCoverage(largest))) largest = view;
        }
        if (largest == null) return null;
        var q = largest.quality();
        var b = active.bindings[largest.id()];
        var crop = PortalCrop.of(largest.bounds(), q.density());
        String mode = b == null ? "Live" : b.mode() == 3 ? "Reprojected" : b.mode() == 2 ? "Surface hold" : "Refreshed";
        if (b == null && (q.ratio() < 1 || Double.isFinite(q.maximumHz()))) mode = "Direct fallback";
        return new Effective(mask.qualityCoverage(largest), crop.width(), crop.height(), q.density(), q.ratio(),
            b == null ? 0 : active.cache.refreshHz(largest.path().key()), b != null && b.held(), b == null ? 0 : b.age(),
            b == null ? 0 : active.cache.allocatedBytes(largest.path().key()), largest.path().depth(), mode);
    }

    void black(BlissPortalMask.View candidate) {
        reserve(candidate.id());
        int kind = candidate.root().mirror() ? 2 : 1;
        current[candidate.id()] = new Context(BLACK, 0, BLACK, 0, new Vector3f(), false, 0, 1, 0, BLACK, 0,
            true, candidate.path().key(), 0, null, candidate.parentId(), candidate.entryPlane(), 0, null,
            false, null, null, null, null, PortalRenderStyle.Grade.IDENTITY, (float) candidate.footprint().coverage(), 0, kind, null, null, null, null, 0, false);
    }

    void publish(BlissPortalMask mask) {
        try {
            if (Arrays.stream(current).anyMatch(context -> context != null)) {
                int index = previous == null ? 0 : 1 - previous.table();
                tables[index].uploadChanges(current);
                var bounds = new Vector4f(layout.width(), layout.height(), 0, 0);
                for (var view : mask.views()) {
                    var area = view.bounds();
                    bounds.x = Math.min(bounds.x, area.x());
                    bounds.y = Math.min(bounds.y, area.y());
                    bounds.z = Math.max(bounds.z, area.x() + area.width());
                    bounds.w = Math.max(bounds.w, area.y() + area.height());
                }
                published = new Frame(mask.texture(), index, bounds, layout, mask);
                entryDepth = mask.entryDepth();
                active = this;
            }
        } finally {
            Arrays.fill(current, null);
        }
    }

    private static final class ContextTable implements AutoCloseable {
        private Context[] resident = new Context[INITIAL_ROWS];
        private int texture;

        private void uploadChanges(Context[] current) {
            if (resident.length != current.length) {
                close();
                resident = new Context[current.length];
            }
            if (Arrays.equals(current, resident)) return;
            int unpackBuffer = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
            int rowLength = glGetInteger(GL_UNPACK_ROW_LENGTH);
            int skipRows = glGetInteger(GL_UNPACK_SKIP_ROWS);
            int skipPixels = glGetInteger(GL_UNPACK_SKIP_PIXELS);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
            glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
            glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
            glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
            try (MemoryStack stack = MemoryStack.stackPush()) {
                if (texture == 0) {
                    texture = glGenTextures();
                    glBindTexture(GL_TEXTURE_2D, texture);
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
                    var empty = MemoryUtil.memCallocFloat(COLUMNS * current.length * 4);
                    try {
                        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA32F, COLUMNS, current.length, 0, GL_RGBA, GL_FLOAT, empty);
                    } finally {
                        MemoryUtil.memFree(empty);
                    }
                } else {
                    glBindTexture(GL_TEXTURE_2D, texture);
                }
                var row = stack.mallocFloat(COLUMNS * 4);
                for (int index = 1; index < current.length; index++) {
                    Context before = resident[index];
                    Context target = current[index];
                    if (Objects.equals(before, target)) {
                        continue;
                    }
                    row.clear();
                    if (target == null) {
                        for (int i = 0; i < COLUMNS * 4; i++) {
                            row.put(0.0F);
                        }
                    } else {
                        target.write(row);
                    }
                    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, index, COLUMNS, 1, GL_RGBA, GL_FLOAT, row.flip());
                    resident[index] = target;
                }
            } finally {
                glBindBuffer(GL_PIXEL_UNPACK_BUFFER, unpackBuffer);
                glPixelStorei(GL_UNPACK_ROW_LENGTH, rowLength);
                glPixelStorei(GL_UNPACK_SKIP_ROWS, skipRows);
                glPixelStorei(GL_UNPACK_SKIP_PIXELS, skipPixels);
            }
        }

        @Override
        public void close() {
            glDeleteTextures(texture);
            texture = 0;
            Arrays.fill(resident, null);
        }
    }

    public static boolean available() {
        return active != null;
    }

    public static int ownerTexture() {
        if (active != null) {
            return active.published.owners();
        }
        return rendering == null ? 0 : rendering.emptyOwners();
    }

    private int emptyOwners() {
        if (emptyOwnerTexture == 0) {
            int previous = glGetInteger(GL_TEXTURE_BINDING_2D);
            int unpackBuffer = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
            emptyOwnerTexture = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, emptyOwnerTexture);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_R32UI, 1, 1, 0, GL_RED_INTEGER, GL_UNSIGNED_INT, 0L);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, unpackBuffer);
            glBindTexture(GL_TEXTURE_2D, previous);
        }
        return emptyOwnerTexture;
    }

    public static int entryDepthTexture() {
        return active == null ? 0 : active.entryDepth;
    }

    public static int contextTexture() {
        return active == null ? 0 : active.tables[active.published.table()].texture;
    }

    public static boolean historyAvailable() {
        return rendering != null && rendering.previous != null;
    }

    public static int previousOwnerTexture() {
        if (historyAvailable()) return rendering.previous.owners();
        return rendering == null ? 0 : rendering.emptyOwners();
    }

    public static int previousContextTexture() {
        return historyAvailable() ? rendering.tables[rendering.previous.table()].texture : 0;
    }

    public static Vector4f ownerBounds() {
        return active == null ? EMPTY_BOUNDS : active.published.bounds();
    }

    public static Vector4f previousOwnerBounds() {
        return historyAvailable() ? rendering.previous.bounds() : EMPTY_BOUNDS;
    }

    @Override
    public void close() {
        if (active == this) {
            active = null;
        }
        if (rendering == this) {
            rendering = null;
        }
        cache.close();
        glDeleteTextures(lightingCounts);
        lightingCounts = 0;
        glDeleteTextures(emptyOwnerTexture);
        emptyOwnerTexture = 0;
        for (var table : tables) table.close();
        published = null;
        previous = null;
    }

    static float linear(int channel) {
        float srgb = (channel & 255) / 255.0F;
        return srgb <= 0.04045F ? srgb / 12.92F : (float) Math.pow((srgb + 0.055F) / 1.055F, 2.4);
    }

    private record Layout(int width, int height, float scale) {}
    private record Frame(int owners, int table, Vector4f bounds, Layout layout, BlissPortalMask mask) {}

    private record Context(EnvironmentState.Color fog, float fogEnd, EnvironmentState.Color sky, float skyFactor,
                           Vector3f sun, boolean skylight, float ambient, float scale, float rain,
                           EnvironmentState.Color blockTint, float fogStart, boolean cycle, UUID path,
                           float sunElevation, PortalShadowAtlas.Sample shadow, int parent, Vector4f entryPlane,
                           int atmosphere, Matrix3f toSource, boolean sharesSky, PortalLightVolume.Sample lights, PortalRfLighting.Sample rf,
                           PortalVaporLighting.Sample vapor, Vector4f weather, PortalRenderStyle.Grade grade,
                           float coverage, float instability, int kind, PortalFrameCache.Binding capture, PortalProjectionSamples samples, Vector3f eyeOffset,
                           Matrix3f rayCorrection, int cameraScreen, boolean camera) {
        void write(FloatBuffer row) {
            row.put(fog.red()).put(fog.green()).put(fog.blue()).put(fogEnd);
            row.put(sky.red()).put(sky.green()).put(sky.blue()).put(skyFactor);
            row.put(sun.x).put(sun.y).put(sun.z).put(skylight ? 1.0F : 0.0F);
            row.put(ambient).put(scale).put(rain).put(cycle ? 2.0F : 1.0F);
            row.put(blockTint.red()).put(blockTint.green()).put(blockTint.blue()).put(fogStart);
            writePathBits(row, path.getMostSignificantBits());
            writePathBits(row, path.getLeastSignificantBits());
            if (shadow == null) {
                for (int i = 0; i < 12; i++) row.put(0);
            } else {
                var transform = shadow.fromSource();
                row.put(transform.m00()).put(transform.m10()).put(transform.m20()).put(transform.m30());
                row.put(transform.m01()).put(transform.m11()).put(transform.m21()).put(transform.m31());
                row.put(transform.m02()).put(transform.m12()).put(transform.m22()).put(transform.m32());
            }
            row.put(shadow == null ? 0 : shadow.tile()).put(sunElevation).put(parent).put(atmosphere);
            if (entryPlane == null) {
                row.put(0).put(0).put(0).put(0);
            } else {
                row.put(entryPlane.x).put(entryPlane.y).put(entryPlane.z).put(entryPlane.w);
            }
            if (toSource == null) {
                for (int i = 0; i < 12; i++) row.put(0);
            } else {
                // The texture stores the inverse rotation used by destination-space lookups.
                row.put(toSource.m00()).put(toSource.m10()).put(toSource.m20()).put(sharesSky ? 1.0F : 0.0F);
                row.put(toSource.m01()).put(toSource.m11()).put(toSource.m21()).put(0);
                row.put(toSource.m02()).put(toSource.m12()).put(toSource.m22()).put(0);
            }
            if (lights == null) {
                row.put(0).put(0).put(0).put(0);
            } else {
                var offset = lights.offset();
                row.put(offset.x).put(offset.y).put(offset.z).put(lights.firstSlice());
            }
            if (rf == null) {
                for (int i = 0; i < 16; i++) row.put(0);
            } else {
                var origin = rf.origin();
                var minimum = rf.minimum();
                var maximum = rf.maximum();
                var phaseOrigin = rf.phaseOrigin();
                row.put(origin.x).put(origin.y).put(origin.z).put(origin.w);
                row.put(minimum.x).put(minimum.y).put(minimum.z).put(0);
                row.put(maximum.x).put(maximum.y).put(maximum.z).put(0);
                row.put(phaseOrigin.x).put(phaseOrigin.y).put(phaseOrigin.z).put(0);
            }
            if (vapor == null) {
                for (int i = 0; i < 16; i++) row.put(0);
            } else {
                var origin = vapor.origin();
                var minimum = vapor.minimum();
                var maximum = vapor.maximum();
                var phase = vapor.phase();
                row.put(origin.x).put(origin.y).put(origin.z).put(origin.w);
                row.put(minimum.x).put(minimum.y).put(minimum.z).put(0);
                row.put(maximum.x).put(maximum.y).put(maximum.z).put(0);
                row.put(phase.x).put(phase.y).put(phase.z).put(phase.w);
            }
            if (weather == null) {
                row.put(0).put(0).put(0).put(0);
            } else {
                row.put(weather.x).put(weather.y).put(weather.z).put(weather.w);
            }
            float exposure = (float) Math.pow(2, grade.exposure());
            row.put(linear(grade.rgb() >> 16) * exposure).put(linear(grade.rgb() >> 8) * exposure)
                .put(linear(grade.rgb()) * exposure).put(grade.desaturation());
            row.put(coverage).put(instability).put(kind).put(samples != null && samples.packEffect().shaderKey() != 0 ? 1 : 0);
            if (capture == null) {
                for (int i = 0; i < 40; i++) row.put(0);
            } else {
                row.put(capture.mode()).put(capture.x()).put(capture.y()).put(capture.age());
                var b = capture.recorded();
                row.put(b.x()).put(b.y()).put(b.width()).put(b.height());
                var m = capture.toRecorded();
                if (m == null) {
                    for (int i = 0; i < 12; i++) row.put(0);
                } else {
                    row.put(m.m00()).put(m.m01()).put(m.m02()).put(0);
                    row.put(m.m10()).put(m.m11()).put(m.m12()).put(0);
                    row.put(m.m20()).put(m.m21()).put(m.m22()).put(0);
                }
                var rays = capture.rayMap();
                if (rays == null) {
                    for (int i = 0; i < 20; i++) row.put(0);
                } else {
                    var d = rays.direction();
                    row.put(d.m00()).put(d.m01()).put(d.m02()).put(0);
                    row.put(d.m10()).put(d.m11()).put(d.m12()).put(0);
                    row.put(d.m20()).put(d.m21()).put(d.m22()).put(0);
                    row.put(rays.offset().x).put(rays.offset().y).put(rays.offset().z).put(0);
                    row.put(rays.eyeDelta().x).put(rays.eyeDelta().y).put(rays.eyeDelta().z).put(0);
                }
            }
            if (samples == null) {
                for (int i = 0; i < PortalProjectionSamples.COLUMNS * 4; i++) row.put(0);
            } else samples.write(row);
            if (eyeOffset == null) row.put(0).put(0).put(0).put(0);
            else row.put(eyeOffset.x).put(eyeOffset.y).put(eyeOffset.z).put(0);
            if (rayCorrection == null) {
                for (int i = 0; i < 12; i++) row.put(0);
            } else {
                row.put(rayCorrection.m00()).put(rayCorrection.m01()).put(rayCorrection.m02()).put(cameraScreen);
                row.put(rayCorrection.m10()).put(rayCorrection.m11()).put(rayCorrection.m12()).put(camera ? 1 : 0);
                row.put(rayCorrection.m20()).put(rayCorrection.m21()).put(rayCorrection.m22()).put(0);
            }
        }

        private static void writePathBits(FloatBuffer row, long bits) {
            for (int shift = 0; shift < Long.SIZE; shift += 16) row.put((float) ((bits >>> shift) & 0xffff));
        }
    }
}
