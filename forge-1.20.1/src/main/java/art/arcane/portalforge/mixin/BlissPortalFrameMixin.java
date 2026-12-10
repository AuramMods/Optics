package art.arcane.portalforge.mixin;

import art.arcane.portalforge.BlissPortalMask;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.targets.RenderTargets;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.uniforms.SystemTimeUniforms;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(value = IrisRenderingPipeline.class, remap = false)
abstract class BlissPortalFrameMixin {
    @Shadow @Final private RenderTargets renderTargets;
    @Unique private final BlissPortalMask optics$mask = new BlissPortalMask();

    @Inject(method = "beginTranslucents", at = @At("HEAD"))
    private void optics$resolveApertures(CallbackInfo ci) {
        if (!optics$mask.pending()) {
            return;
        }
        String pack = Iris.getCurrentPackName();
        if (!"AuramBliss".equals(pack) && !"AuramBliss.zip".equals(pack)) {
            return;
        }
        var active = Iris.getCurrentPack().orElseThrow();
        var options = active.getShaderPackOptions().getOptionValues();
        boolean taa = options.getBooleanValueOrDefault("TAA");
        float scale = taa && options.getBooleanValueOrDefault("TAA_UPSCALING")
            ? Float.parseFloat(options.getStringValueOrDefault("SCALE_FACTOR")) : 1.0F;
        var state = CapturedRenderingState.INSTANCE;
        optics$mask.draw(state.getGbufferModelView(), state.getGbufferProjection(), renderTargets.getDepthTexture(),
            renderTargets.getCurrentWidth(), renderTargets.getCurrentHeight(), scale,
            taa ? SystemTimeUniforms.COUNTER.getAsInt() & 7 : -1, SystemTimeUniforms.TIMER.getFrameTimeCounter());
    }

    @Inject(method = "destroy", at = @At("HEAD"))
    private void optics$releaseApertures(CallbackInfo ci) {
        optics$mask.close();
    }
}
