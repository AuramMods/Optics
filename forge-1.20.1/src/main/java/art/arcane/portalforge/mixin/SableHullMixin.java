package art.arcane.portalforge.mixin;

import art.arcane.portalforge.VesselRenderer;
import dev.ryanhcode.sable.sublevel.render.vanilla.VanillaChunkedSubLevelRenderData;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.render.vanilla.VanillaChunkedSubLevelRenderData", remap = false)
abstract class SableHullMixin {
    @Inject(method = "renderChunkedSubLevel", at = @At("HEAD"), cancellable = true)
    private void optics$renderHalves(RenderType layer, ShaderInstance shader, Matrix4f view, double cameraX,
                                     double cameraY, double cameraZ, CallbackInfoReturnable<Integer> callback) {
        var data = (VanillaChunkedSubLevelRenderData) (Object) this;
        int draws = VesselRenderer.draw(data, layer, shader, view, cameraX, cameraY, cameraZ);
        if (draws >= 0) callback.setReturnValue(draws);
    }
}
