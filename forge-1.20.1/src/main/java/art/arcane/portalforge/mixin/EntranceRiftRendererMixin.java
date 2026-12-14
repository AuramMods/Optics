package art.arcane.portalforge.mixin;

import art.arcane.portalforge.BlissPortalMask;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "org.dimdev.dimdoors.client.EntranceRiftBlockEntityRenderer", remap = false)
abstract class EntranceRiftRendererMixin {
    @Inject(method = "render(Lorg/dimdev/dimdoors/block/entity/EntranceRiftBlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)V",
        at = @At(value = "INVOKE", target = "Lorg/dimdev/dimdoors/api/client/DimensionalPortalRenderer;renderDimensionalPortal(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lorg/dimdev/dimdoors/api/client/Transformer;FIIZ)V"),
        cancellable = true, require = 0)
    private void optics$replaceSurface(@Coerce BlockEntity rift, float tick, PoseStack poses, MultiBufferSource buffers,
                                       int light, int overlay, CallbackInfo callback) {
        if (BlissPortalMask.projectsRift(rift)) callback.cancel();
    }
}
