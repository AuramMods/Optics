package art.arcane.portalforge;

import art.arcane.optics.math.Vec3d;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix3fc;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.joml.Vector4i;
import org.joml.Vector4ic;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.lwjgl.opengl.GL11C.GL_CCW;
import static org.lwjgl.opengl.GL11C.GL_CW;
import static org.lwjgl.opengl.GL11C.GL_FRONT_FACE;
import static org.lwjgl.opengl.GL11C.glGetInteger;
import static org.lwjgl.opengl.GL11C.glFrontFace;

/** Optional boundary to the Voxy version that supports direct Optics draws. */
final class VoxyPortalTerrain implements AutoCloseable {
    private static final String ENTRY = "me.cortex.voxy.client.core.PortalLodRenderer";
    private static final float NEAR = 0.5F;
    private static final float FAR = 48_000.0F;
    private final java.util.function.Function<ResourceLocation, long[]> nearSections;

    VoxyPortalTerrain(PortalTerrainCache cache) {
        nearSections = cache::nearCoverage;
    }

    private AutoCloseable renderer;
    private Method render;
    private Method renderVolume;
    private Method renderCropped;
    private Method renderTranslucent, renderTranslucentCropped;
    private Method keepResident;
    private Method prepareShadow;
    private Method renderShadow;
    private Method finish;
    private boolean unavailable;
    private final Map<UUID, Stages> stages = new HashMap<>();

    private static final class Stages {
        final ResourceLocation world;
        int seen;
        boolean opaque, translucent, shadow;

        Stages(ResourceLocation world) { this.world = world; }
    }

    int render(BlissPortalMask mask, BlissPortalMask.View candidate, BlissPortalTerrain.Destination path,
               Matrix4fc baseProjection, Matrix4fc view, int frame, int stamp, int width, int height,
               int nearDepth, float scale, float jitterX, float jitterY, PortalCaptureTargets capture, int resolveVao) {
        if (unavailable) return 0;
        if (renderer == null) {
            PortalFrameBudget.FRAME.run(PortalFrameBudget.Work.VOXY, this::open);
            return 0;
        }
        var target = candidate.root().target();
        var environment = ClientPortalViews.environment(target.id());
        if (environment == null) return 0;
        boolean croppedTarget = capture != null && renderCropped != null && (!path.depthClip() || renderTranslucentCropped != null);
        if (croppedTarget && !capture.prepareLod()) return 0;
        var id = candidate.path().key();
        var stage = stages.get(id);
        if (stage == null || !stage.world.equals(target.opening().dimension())) {
            stage = new Stages(target.opening().dimension());
            stages.put(id, stage);
        }
        stage.seen = frame;
        var dimension = environment.state().dimension();
        var bounds = candidate.bounds();
        var viewport = new Vector4i(bounds.x(), bounds.y(), bounds.width(), bounds.height());
        var p = new Matrix4f(baseProjection).m22((FAR + NEAR) / (NEAR - FAR))
            .m32(2 * FAR * NEAR / (NEAR - FAR));
        var projection = new Matrix4f().translation(scale - 1.0F + jitterX, scale - 1.0F + jitterY, 0)
            .scale(scale, scale, 1).mul(p);
        var cullingProjection = new Matrix4f().translation(scale - 1.0F, scale - 1.0F, 0)
            .scale(scale, scale, 1).mul(p);
        // Preserve the near terrain's off-axis display mapping when extending the LOD depth range.
        var destinationView = new Matrix4f(view);
        // Camera displays already incorporate the observer's translated eye in the screen homography.
        if (path.throughCamera()) destinationView.setTranslation(0, 0, 0);
        destinationView.mul(new Matrix4f(path.rasterBasis()))
            .scale(1.0F / path.sourceToDestinationScale());
        var normal = path.clipNormal();
        float distance = (float) path.eye().subtract(path.exit()).dot(normal);
        var plane = new Vector4f((float) normal.x(), (float) normal.y(), (float) normal.z(), distance);
        // A mirror's view reflects screen-space winding, so any face culling Voxy keeps enabled must flip with it.
        boolean mirrored = path.reversesWinding();
        int winding = mirrored ? glGetInteger(GL_FRONT_FACE) : GL_CCW;
        boolean cold = !stage.opaque;
        if (cold && !PortalFrameBudget.FRAME.take(PortalFrameBudget.Work.VOXY, 0)) return 0;
        if (mirrored) glFrontFace(winding == GL_CCW ? GL_CW : GL_CCW);
        try {
            Object[] arguments = {candidate.path().key(), target.opening().dimension(),
                dimension.minY(), dimension.minY() + dimension.height(), frame, stamp, projection, cullingProjection, destinationView,
                path.eye().x(), path.eye().y(), path.eye().z(), path.projection(), path.sourceRotation(), plane, viewport,
                width, height, mask.texture(), nearDepth, candidate.id(), candidate.query()};
            if (croppedTarget) {
                var region = capture.crop().bounds();
                if (capture.crop().stable()) projection.set(cullingProjection);
                viewport.set(region.x(), region.y(), region.width(), region.height());
                int n = arguments.length;
                var cropped = Arrays.copyOf(arguments, n + 6);
                cropped[n] = path.depthClip() ? mask.surfaceDepth(candidate) : 0;
                cropped[n + 1] = capture.lodFramebuffer();
                cropped[n + 2] = capture.nearDepth();
                cropped[n + 3] = capture.width();
                cropped[n + 4] = capture.height();
                cropped[n + 5] = (java.util.function.IntConsumer) fbo -> capture.resolveLod(fbo, candidate, resolveVao,
                    width, height, mask.texture(), stamp, path.depthClip() ? mask.surfaceDepth(candidate) : 0);
                return (int) renderCropped.invoke(renderer, cropped);
            }
            if (path.depthClip() && renderVolume != null) {
                var volumeArguments = Arrays.copyOf(arguments, arguments.length + 1);
                volumeArguments[arguments.length] = mask.surfaceDepth(candidate);
                return (int) renderVolume.invoke(renderer, volumeArguments);
            }
            return (int) render.invoke(renderer, arguments);
        } catch (ReflectiveOperationException failure) {
            disable(failure);
            return 0;
        } finally {
            if (mirrored) glFrontFace(winding);
            if (cold) {
                stage.opaque = true;
                PortalFrameBudget.FRAME.finish();
            }
        }
    }

    void keepResident(UUID path, int frame) {
        if (keepResident == null || renderer == null) return;
        var stage = stages.get(path);
        if (stage != null) stage.seen = frame;
        try {
            keepResident.invoke(renderer, path, frame);
        } catch (ReflectiveOperationException failure) {
            LogUtils.getLogger().error("Could not retain the covered destination's Voxy terrain", failure);
            keepResident = null;
        }
    }

    boolean supportsTranslucency() {
        return renderTranslucent != null;
    }

    boolean supportsCroppedTranslucency() { return renderTranslucentCropped != null; }

    void renderTranslucent(UUID path, int frame, int target, int opaqueDepth, int lodDistances, int contexts,
                           float depthProjection, long[] nearSections, PortalCrop crop) {
        if (renderTranslucent == null || renderer == null) return;
        var stage = stages.get(path);
        if (stage == null || !stage.opaque) return;
        boolean cold = !stage.translucent;
        if (cold && !PortalFrameBudget.FRAME.take(PortalFrameBudget.Work.VOXY, 0)) return;
        long start = PortalLoadTrace.start();
        try {
            if (crop != null) {
                renderTranslucentCropped.invoke(renderer, path, frame, target, opaqueDepth, lodDistances, contexts,
                    depthProjection, nearSections, crop.width(), crop.height());
                return;
            }
            renderTranslucent.invoke(renderer, path, frame, target, opaqueDepth, lodDistances, contexts,
                depthProjection, nearSections);
        } catch (ReflectiveOperationException failure) {
            LogUtils.getLogger().error("Voxy could not draw destination translucent terrain", failure);
            renderTranslucent = null;
        } finally {
            PortalLoadTrace.elapsed(PortalLoadTrace.Field.voxyTranslucentNs, start);
            if (cold) {
                stage.translucent = true;
                PortalFrameBudget.FRAME.finish();
            }
        }
    }

    long prepareShadow(UUID path, int frame, int tile, Matrix4fc lightSpace, Vec3d anchor, float radius, int resolution) {
        if (prepareShadow == null || renderer == null) return 0;
        var stage = stages.get(path);
        if (stage == null || !stage.opaque || stage.seen != frame) return 0;
        boolean cold = !stage.shadow;
        if (cold && !PortalFrameBudget.FRAME.take(PortalFrameBudget.Work.VOXY, 0)) return 0;
        long start = PortalLoadTrace.start();
        try {
            return (long) prepareShadow.invoke(renderer, path, frame, tile, lightSpace,
                anchor.x(), anchor.y(), anchor.z(), radius, resolution);
        } catch (ReflectiveOperationException failure) {
            disableShadows(failure);
            return 0;
        } finally {
            PortalLoadTrace.elapsed(PortalLoadTrace.Field.voxyShadowNs, start);
            if (cold) {
                stage.shadow = true;
                PortalFrameBudget.FRAME.finish();
            }
        }
    }

    boolean renderShadow(int frame, int tile, long[] nearSections) {
        if (renderShadow == null || renderer == null) return false;
        try {
            return (boolean) renderShadow.invoke(renderer, frame, tile, nearSections);
        } catch (ReflectiveOperationException failure) {
            disableShadows(failure);
            return false;
        }
    }

    private void disableShadows(ReflectiveOperationException failure) {
        LogUtils.getLogger().error("Voxy could not draw destination sunlight casters", failure);
        prepareShadow = renderShadow = null;
    }

    private boolean open() {
        if (unavailable) return false;
        if (renderer != null) return true;
        long start = PortalLoadTrace.start();
        try {
            var type = Class.forName(ENTRY);
            render = type.getMethod("render", UUID.class, ResourceLocation.class, int.class, int.class, int.class, int.class,
                Matrix4fc.class, Matrix4fc.class, Matrix4fc.class, double.class, double.class, double.class, Matrix4fc.class, Matrix3fc.class,
                Vector4fc.class, Vector4ic.class, int.class, int.class, int.class, int.class, int.class, int.class);
            var signature = render.getParameterTypes();
            var volumeSignature = Arrays.copyOf(signature, signature.length + 1);
            volumeSignature[signature.length] = int.class;
            try {
                renderVolume = type.getMethod("render", volumeSignature);
            } catch (NoSuchMethodException olderVersion) {
                renderVolume = null;
            }
            var cropSignature = Arrays.copyOf(volumeSignature, volumeSignature.length + 5);
            Arrays.fill(cropSignature, volumeSignature.length, cropSignature.length - 1, int.class);
            cropSignature[cropSignature.length - 1] = java.util.function.IntConsumer.class;
            try {
                renderCropped = type.getMethod("renderCropped", cropSignature);
            } catch (NoSuchMethodException olderVersion) {
                renderCropped = null;
            }
            try {
                renderTranslucentCropped = type.getMethod("renderTranslucentCropped", UUID.class, int.class, int.class,
                    int.class, int.class, int.class, float.class, long[].class, int.class, int.class);
            } catch (NoSuchMethodException olderVersion) {
                renderTranslucentCropped = null;
            }
            finish = type.getMethod("finish", int.class);
            try {
                keepResident = type.getMethod("keepResident", UUID.class, int.class);
            } catch (NoSuchMethodException olderVersion) {
                keepResident = null;
            }
            try {
                renderTranslucent = type.getMethod("renderTranslucent", UUID.class, int.class, int.class, int.class,
                    int.class, int.class, float.class, long[].class);
            } catch (NoSuchMethodException olderVersion) {
                renderTranslucent = null;
            }
            try {
                prepareShadow = type.getMethod("prepareShadow", UUID.class, int.class, int.class, Matrix4fc.class,
                    double.class, double.class, double.class, float.class, int.class);
                renderShadow = type.getMethod("renderShadow", int.class, int.class, long[].class);
            } catch (NoSuchMethodException olderVersion) {
                prepareShadow = renderShadow = null;
            }
            renderer = (AutoCloseable) type.getConstructor().newInstance();
            try {
                type.getMethod("setNearSectionProvider", java.util.function.Function.class).invoke(renderer, nearSections);
            } catch (NoSuchMethodException olderVersion) {
                // These builds resolve only against near depth.
            }
            return true;
        } catch (ClassNotFoundException unavailableVersion) {
            unavailable = true;
            return false;
        } catch (ReflectiveOperationException failure) {
            disable(failure);
            return false;
        } finally {
            PortalLoadTrace.elapsed(PortalLoadTrace.Field.openNs, start);
        }
    }

    void finish(int frame) {
        if (renderer == null) return;
        stages.values().removeIf(stage -> frame - stage.seen > 120);
        try {
            finish.invoke(renderer, frame);
        } catch (ReflectiveOperationException failure) {
            disable(failure);
        }
    }

    private void disable(Exception failure) {
        LogUtils.getLogger().error("Voxy could not draw a destination aperture", failure);
        unavailable = true;
        close();
    }

    @Override
    public void close() {
        stages.clear();
        if (renderer == null) return;
        try {
            renderer.close();
        } catch (Exception failure) {
            LogUtils.getLogger().error("Could not release the Voxy destination renderer", failure);
        } finally {
            renderer = null;
        }
    }
}
