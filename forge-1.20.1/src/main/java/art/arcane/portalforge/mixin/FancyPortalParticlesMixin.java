package art.arcane.portalforge.mixin;

import art.arcane.portalforge.BlissPortalLighting;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.ShaderRenderingPipeline;
import net.irisshaders.iris.pipeline.programs.ShaderKey;
import net.minecraft.client.renderer.ShaderInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "hantonik.fbp.platform.services.ForgeClientHelper", remap = false)
abstract class FancyPortalParticlesMixin {
    // FBP emits block-format vertices. MOVING_BLOCK writes opaque material data after deferred lighting.
    @Inject(method = "getBlockTranslucentShader", at = @At("HEAD"), cancellable = true)
    private void optics$shadeLocalDebris(CallbackInfoReturnable<ShaderInstance> ci) {
        if (BlissPortalLighting.available() && Iris.getPipelineManager().getPipelineNullable() instanceof ShaderRenderingPipeline pipeline) {
            var shader = pipeline.getShaderMap().getShader(ShaderKey.TERRAIN_TRANSLUCENT);
            if (shader != null) ci.setReturnValue(shader);
        }
    }
}
