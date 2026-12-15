package art.arcane.portalforge;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.lang.reflect.Method;

/** Optional boundary to AuramCore's destination RF volumes. */
final class PortalRfLighting implements AutoCloseable {
    private AutoCloseable volumes;
    private Method visible;
    private Method texture;
    private boolean unavailable;

    Sample sample(BlissPortalMask.View view, BlissPortalTerrain.Destination path, int frame) {
        if (unavailable) return null;
        if (volumes == null) {
            PortalFrameBudget.FRAME.run(PortalFrameBudget.Work.FIELDS, this::open);
            return null;
        }
        var opening = view.root().target().opening();
        try {
            var region = (int[]) visible.invoke(volumes, opening.dimension(), view.root().destinationBlock(ClientPortalViews.animationTime()), frame);
            if (region == null) return null;
            var eye = path.eye();
            var origin = new Vector4f((float) (eye.x() - region[0]), (float) (eye.y() - region[1]),
                (float) (eye.z() - region[2]), region[3] + 1);
            var minimum = new Vector3f(region[4], region[5], region[6]);
            var maximum = new Vector3f(region[7], region[8], region[9]);
            var phaseOrigin = new Vector3f(region[0] & 255, region[1] & 255, region[2] & 255);
            return new Sample(origin, minimum, maximum, phaseOrigin);
        } catch (ReflectiveOperationException failure) {
            failed(failure);
            return null;
        }
    }

    int texture() {
        if (volumes == null) return 0;
        try {
            return (int) texture.invoke(volumes);
        } catch (ReflectiveOperationException failure) {
            failed(failure);
            return 0;
        }
    }

    private boolean open() {
        if (unavailable) return false;
        if (volumes != null) return true;
        try {
            var type = Class.forName("art.arcane.auram.rf.client.PortalRfVolumes");
            visible = type.getMethod("visible", ResourceLocation.class, BlockPos.class, int.class);
            texture = type.getMethod("texture");
            volumes = (AutoCloseable) type.getConstructor().newInstance();
            return true;
        } catch (ClassNotFoundException oldCore) {
            unavailable = true;
            return false;
        } catch (ReflectiveOperationException failure) {
            failed(failure);
            return false;
        }
    }

    private void failed(ReflectiveOperationException failure) {
        unavailable = true;
        LogUtils.getLogger().error("Could not bind AuramCore's destination RF field", failure);
        close();
    }

    @Override
    public void close() {
        if (volumes == null) return;
        try {
            volumes.close();
        } catch (Exception failure) {
            LogUtils.getLogger().error("Could not release AuramCore's destination RF field", failure);
        } finally {
            volumes = null;
        }
    }

    record Sample(Vector4f origin, Vector3f minimum, Vector3f maximum, Vector3f phaseOrigin) {}
}
