package art.arcane.portalforge.mixin;

import art.arcane.portalforge.ClientTransit;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
abstract class VesselEntityMixin {
    @Inject(method = {"renderEntity", "m_109517_"}, at = @At("HEAD"), cancellable = true, remap = false)
    private void optics$crew(Entity entity, double cameraX, double cameraY, double cameraZ, float partial,
                             PoseStack stack, MultiBufferSource source, CallbackInfo callback) {
        if (ClientTransit.active() && ClientTransit.replaces(entity.getUUID())) callback.cancel();
    }
}
