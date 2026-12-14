package art.arcane.portalforge.mixin;

import art.arcane.portalforge.BlissPortalMask;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "org.dimdev.dimdoors.client.DetachedRiftBlockEntityRenderer", remap = false)
abstract class DetachedRiftRendererMixin {
    @Inject(method = "renderCrack", at = @At("HEAD"), cancellable = true, require = 0)
    private void optics$replaceCrack(VertexConsumer vertices, PoseStack poses, @Coerce BlockEntity rift, CallbackInfo callback) {
        if (BlissPortalMask.projectsRift(rift)) callback.cancel();
    }

    @ModifyArg(method = "renderCrack", index = 4, require = 0, at = @At(value = "INVOKE",
        target = "Lorg/dimdev/dimdoors/client/RiftCrackRenderer;drawCrack(Lorg/joml/Matrix4f;Lcom/mojang/blaze3d/vertex/VertexConsumer;FLorg/dimdev/dimdoors/client/RiftCurves$PolygonInfo;DJ)V"))
    private double optics$boundFallbackCrack(double size) {
        return Math.min(size, 1.0);
    }
}
