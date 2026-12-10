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
import java.util.UUID;

/** Optional boundary to the Voxy version that supports direct Optics draws. */
final class VoxyPortalTerrain implements AutoCloseable {
    private static final String ENTRY = "me.cortex.voxy.client.core.PortalLodRenderer";
    private static final float NEAR = 0.5F;
    private static final float FAR = 48_000.0F;
    private AutoCloseable renderer;
    private Method render;
    private Method renderTranslucent;
    private Method keepResident;
    private Method prepareShadow;
    private Method renderShadow;
    private Method finish;
    private boolean unavailable;

    int render(BlissPortalMask mask, BlissPortalMask.View candidate, BlissPortalTerrain.Destination path,
               Matrix4fc baseProjection, Matrix4fc view, int frame, int stamp, int width, int height,
               int nearDepth, float scale, float jitterX, float jitterY) {
        if (!open()) return 0;
        var target = candidate.root().target();
        var environment = ClientPortalViews.environment(target.id());
        if (environment == null) return 0;
        var dimension = environment.state().dimension();
        var bounds = candidate.bounds();
        var viewport = new Vector4i(bounds.x(), bounds.y(), bounds.width(), bounds.height());
        var p = new Matrix4f(baseProjection).m22((FAR + NEAR) / (NEAR - FAR))
            .m32(2 * FAR * NEAR / (NEAR - FAR));
        var projection = new Matrix4f().translation(scale - 1.0F + jitterX, scale - 1.0F + jitterY, 0)
            .scale(scale, scale, 1).mul(p);
        var cullingProjection = new Matrix4f().translation(scale - 1.0F, scale - 1.0F, 0)
            .scale(scale, scale, 1).mul(p);
        var destinationView = new Matrix4f(view).mul(new Matrix4f(path.sourceRotation()))
            .scale(1.0F / path.sourceToDestinationScale());
        var normal = path.clipNormal();
        float distance = (float) path.eye().subtract(path.exit()).dot(normal);
        var plane = new Vector4f((float) normal.x(), (float) normal.y(), (float) normal.z(), distance);
        try {
            return (int) render.invoke(renderer, candidate.path().key(), target.opening().dimension(),
                dimension.minY(), dimension.minY() + dimension.height(), frame, stamp, projection, cullingProjection, destinationView,
                path.eye().x(), path.eye().y(), path.eye().z(), path.projection(), path.sourceRotation(), plane, viewport,
                width, height, mask.texture(), nearDepth, candidate.id(), candidate.query());
        } catch (ReflectiveOperationException failure) {
            disable(failure);
            return 0;
        }
    }

    void keepResident(UUID path, int frame) {
        if (keepResident == null || renderer == null) return;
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

    void renderTranslucent(UUID path, int frame, int target, int opaqueDepth, int lodDistances, int contexts,
                           float depthProjection, long[] nearSections) {
        if (renderTranslucent == null || renderer == null) return;
        try {
            renderTranslucent.invoke(renderer, path, frame, target, opaqueDepth, lodDistances, contexts,
                depthProjection, nearSections);
        } catch (ReflectiveOperationException failure) {
            LogUtils.getLogger().error("Voxy could not draw destination translucent terrain", failure);
            renderTranslucent = null;
        }
    }

    long prepareShadow(UUID path, int frame, int tile, Matrix4fc lightSpace, Vec3d anchor, float radius, int resolution) {
        if (prepareShadow == null || renderer == null) return 0;
        try {
            return (long) prepareShadow.invoke(renderer, path, frame, tile, lightSpace,
                anchor.x(), anchor.y(), anchor.z(), radius, resolution);
        } catch (ReflectiveOperationException failure) {
            disableShadows(failure);
            return 0;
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
        try {
            var type = Class.forName(ENTRY);
            render = type.getMethod("render", UUID.class, ResourceLocation.class, int.class, int.class, int.class, int.class,
                Matrix4fc.class, Matrix4fc.class, Matrix4fc.class, double.class, double.class, double.class, Matrix4fc.class, Matrix3fc.class,
                Vector4fc.class, Vector4ic.class, int.class, int.class, int.class, int.class, int.class, int.class);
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
            return true;
        } catch (ClassNotFoundException unavailableVersion) {
            unavailable = true;
            return false;
        } catch (ReflectiveOperationException failure) {
            disable(failure);
            return false;
        }
    }

    void finish(int frame) {
        if (renderer == null) return;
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
