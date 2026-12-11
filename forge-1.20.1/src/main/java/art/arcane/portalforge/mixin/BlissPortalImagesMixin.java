package art.arcane.portalforge.mixin;

import art.arcane.portalforge.BlissPortalLighting;
import com.google.common.collect.ImmutableSet;
import net.irisshaders.iris.gl.image.ImageHolder;
import net.irisshaders.iris.gl.texture.InternalTextureFormat;
import net.irisshaders.iris.samplers.IrisImages;
import net.irisshaders.iris.targets.RenderTargets;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Supplier;

@Pseudo
@Mixin(value = IrisImages.class, remap = false)
abstract class BlissPortalImagesMixin {
    @Inject(method = "addRenderTargetImages", at = @At("HEAD"))
    private static void optics$bindCapture(ImageHolder images, Supplier<ImmutableSet<Integer>> flipped,
                                           RenderTargets targets, CallbackInfo callback) {
        images.addTextureImage(BlissPortalLighting::lightingProbeImage, InternalTextureFormat.R32UI, "opticsLightingCounts");
        images.addTextureImage(BlissPortalLighting::captureVolumeFaces, InternalTextureFormat.R32UI, "opticsVolumeFaces");
        images.addTextureImage(BlissPortalLighting::captureKeys, InternalTextureFormat.RGBA32UI, "opticsCaptureKeys");
        images.addTextureImage(BlissPortalLighting::previousCaptureColor, InternalTextureFormat.RGBA32F, "opticsHistoryColor");
        images.addTextureImage(BlissPortalLighting::previousCaptureKeys, InternalTextureFormat.RGBA32UI, "opticsHistoryKeys");
        images.addTextureImage(BlissPortalLighting::captureTexture, InternalTextureFormat.RGBA32F, "opticsCaptureAtlas");
    }
}
