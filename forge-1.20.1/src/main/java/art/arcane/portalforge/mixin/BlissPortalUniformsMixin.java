package art.arcane.portalforge.mixin;

import art.arcane.portalforge.BlissPortalLighting;
import net.irisshaders.iris.gl.state.FogMode;
import net.irisshaders.iris.gl.uniform.DynamicUniformHolder;
import net.irisshaders.iris.gl.uniform.UniformUpdateFrequency;
import net.irisshaders.iris.uniforms.CommonUniforms;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(value = CommonUniforms.class, remap = false)
abstract class BlissPortalUniformsMixin {
    @Inject(method = "addDynamicUniforms", at = @At("HEAD"))
    private static void optics$addPortalUniforms(DynamicUniformHolder uniforms, FogMode mode, CallbackInfo callback) {
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "opticsPortalDataReady", BlissPortalLighting::available);
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "opticsPortalVaporReady", BlissPortalLighting::hasVaporVolume);
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "opticsPortalRfReady", BlissPortalLighting::hasRfVolume);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "opticsPortalLodStamp", BlissPortalLighting::lodDistanceStamp);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "opticsPortalMotionShadowTiles", BlissPortalLighting::motionShadowTiles);
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "opticsPortalTranslucencyReady", BlissPortalLighting::hasTranslucentLayers);
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "opticsPortalHistoryReady", BlissPortalLighting::historyAvailable);
        uniforms.uniform4f(UniformUpdateFrequency.PER_FRAME, "opticsPortalBounds", BlissPortalLighting::ownerBounds);
        uniforms.uniform4f(UniformUpdateFrequency.PER_FRAME, "opticsPortalPreviousBounds", BlissPortalLighting::previousOwnerBounds);
    }
}
