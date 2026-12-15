package art.arcane.portalforge.mixin;

import art.arcane.portalforge.ClientTransit;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.ClientSubLevel", remap = false)
abstract class SableUntrackMixin {
    @Inject(method = "onRemove", at = @At("HEAD"))
    private void optics$untrack(CallbackInfo callback) {
        ClientTransit.untrack(((ClientSubLevel) (Object) this).getUniqueId());
    }
}
