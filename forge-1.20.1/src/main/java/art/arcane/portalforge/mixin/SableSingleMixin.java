package art.arcane.portalforge.mixin;

import art.arcane.portalforge.VesselRenderer;
import dev.ryanhcode.sable.sublevel.render.vanilla.VanillaSingleSubLevelRenderData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.render.vanilla.VanillaSingleSubLevelRenderData", remap = false)
abstract class SableSingleMixin {
    @Inject(method = "renderSingleBlock", at = @At("HEAD"), cancellable = true)
    private void optics$single(CallbackInfo callback) {
        if (VesselRenderer.split(((VanillaSingleSubLevelRenderData) (Object) this).getSubLevel())) callback.cancel();
    }
}
