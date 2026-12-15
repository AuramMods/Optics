package art.arcane.portalforge;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector4f;

import java.lang.reflect.Method;

/** Optional boundary to the destination weather atlas in AuramCore. */
final class PortalWeatherLighting implements AutoCloseable {
    private AutoCloseable atlas;
    private Method visible;
    private Method texture;
    private boolean unavailable;

    Vector4f sample(BlissPortalMask.View view, BlissPortalTerrain.Destination path) {
        if (unavailable) return null;
        if (atlas == null) {
            PortalFrameBudget.FRAME.run(PortalFrameBudget.Work.FIELDS, this::open);
            return null;
        }
        var opening = view.root().target().opening();
        try {
            var tile = (int[]) visible.invoke(atlas, opening.dimension(), view.root().destinationBlock(ClientPortalViews.animationTime()));
            if (tile == null) return null;
            var eye = path.eye();
            return new Vector4f((float) (eye.x() - tile[0]), (float) (eye.z() - tile[1]), tile[2] + 1, tile[3]);
        } catch (ReflectiveOperationException failure) {
            failed(failure);
            return null;
        }
    }

    int texture() {
        if (atlas == null) return 0;
        try {
            return (int) texture.invoke(atlas);
        } catch (ReflectiveOperationException failure) {
            failed(failure);
            return 0;
        }
    }

    private boolean open() {
        if (unavailable) return false;
        if (atlas != null) return true;
        try {
            var type = Class.forName("art.arcane.auram.weather.client.PortalWeatherAtlas");
            visible = type.getMethod("visible", ResourceLocation.class, BlockPos.class);
            texture = type.getMethod("texture");
            atlas = (AutoCloseable) type.getConstructor().newInstance();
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
        LogUtils.getLogger().error("Could not bind AuramCore's destination weather atlas", failure);
        close();
    }

    @Override
    public void close() {
        if (atlas == null) return;
        try {
            atlas.close();
        } catch (Exception failure) {
            LogUtils.getLogger().error("Could not release AuramCore's destination weather atlas", failure);
        } finally {
            atlas = null;
        }
    }
}
