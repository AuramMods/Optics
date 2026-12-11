package art.arcane.portalforge.mixin;

import art.arcane.portalforge.BlissPortalParticles;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.LightTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "forge.fun.qu_an.minecraft.asyncparticles.client.AsyncRenderer", remap = false)
abstract class AsyncPortalParticlesMixin {
    @Shadow public static void irisOpaque(PoseStack pose, float tick, Camera camera, LightTexture light, boolean async) { throw new AssertionError(); }
    @Shadow public static void irisCustom(PoseStack pose, float tick, Camera camera, LightTexture light) { throw new AssertionError(); }
    @Shadow public static void endAll(PoseStack pose, float tick, Camera camera, LightTexture light, boolean async) { throw new AssertionError(); }

    @Inject(method = "irisOpaque", at = @At("HEAD"), cancellable = true)
    private static void optics$delayOpaque(PoseStack pose, float tick, Camera camera, LightTexture light, boolean async, CallbackInfo ci) {
        if (BlissPortalParticles.beforeMask()) {
            BlissPortalParticles.defer(() -> irisOpaque(pose, tick, camera, light, async));
            ci.cancel();
        }
    }

    @Inject(method = "irisCustom", at = @At("HEAD"), cancellable = true)
    private static void optics$delayCustom(PoseStack pose, float tick, Camera camera, LightTexture light, CallbackInfo ci) {
        if (BlissPortalParticles.beforeMask()) {
            BlissPortalParticles.defer(() -> irisCustom(pose, tick, camera, light));
            ci.cancel();
        }
    }

    @Inject(method = "endAll", at = @At("HEAD"), cancellable = true)
    private static void optics$delayCombined(PoseStack pose, float tick, Camera camera, LightTexture light, boolean async, CallbackInfo ci) {
        if (BlissPortalParticles.beforeMask()) {
            BlissPortalParticles.defer(() -> endAll(pose, tick, camera, light, async));
            ci.cancel();
        }
    }
}
