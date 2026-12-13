package art.arcane.portalforge.mixin;

import art.arcane.portalforge.BlissPortalLighting;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import net.irisshaders.iris.gl.sampler.SamplerHolder;
import net.irisshaders.iris.gl.texture.TextureAccess;
import net.irisshaders.iris.gl.texture.TextureType;
import net.irisshaders.iris.samplers.IrisSamplers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(value = IrisSamplers.class, remap = false)
abstract class BlissPortalSamplersMixin {
    @Inject(method = "addCustomTextures", at = @At("HEAD"))
    private static void optics$addPortalSamplers(SamplerHolder samplers,
            Object2ObjectMap<String, TextureAccess> textures, CallbackInfo callback) {
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, BlissPortalLighting::shimmerTexture, null, "opticsDisconnectedSurface");
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, BlissPortalLighting::ownerTexture, null, "opticsPortalOwners");
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, BlissPortalLighting::entryDepthTexture, null, "opticsPortalEntryDepth");
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, BlissPortalLighting::contextTexture, null, "opticsPortalContexts");
        samplers.addDynamicSampler(TextureType.TEXTURE_3D, BlissPortalLighting::lightVolumeTexture, null,
            "opticsPortalLightVolume");
        samplers.addDynamicSampler(TextureType.TEXTURE_3D, BlissPortalLighting::rfVolumeTexture,
            null, "opticsPortalRfVolume");
        samplers.addDynamicSampler(TextureType.TEXTURE_3D, BlissPortalLighting::vaporVolumeTexture,
            null, "opticsPortalVaporVolume");
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, BlissPortalLighting::weatherAtlasTexture,
            null, "opticsPortalWeather");
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, BlissPortalLighting::shadowAtlasTexture, null, "opticsPortalShadowAtlas");
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, BlissPortalLighting::motionShadowAtlasTexture, null,
            "opticsPortalMotionShadowAtlas");
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, BlissPortalLighting::lodDistanceTexture, null, "opticsPortalLodDistances");
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, BlissPortalLighting::translucentOpticalDepth, null,
            "opticsPortalTranslucentOpticalDepth");
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, BlissPortalLighting::translucentScattering, null,
            "opticsPortalTranslucentScattering");
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, BlissPortalLighting::previousOwnerTexture, null,
            "opticsPortalPreviousOwners");
        samplers.addDynamicSampler(TextureType.TEXTURE_2D, BlissPortalLighting::previousContextTexture, null,
            "opticsPortalPreviousContexts");
    }
}
