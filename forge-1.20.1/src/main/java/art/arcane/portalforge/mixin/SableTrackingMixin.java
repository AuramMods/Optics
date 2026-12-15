package art.arcane.portalforge.mixin;

import art.arcane.portalforge.ShipTracking;
import art.arcane.portalforge.api.PortalShipRemoved;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.common.MinecraftForge;
import net.minecraft.world.entity.player.Player;
import org.joml.Vector3dc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.system.SubLevelTrackingSystem", remap = false)
abstract class SableTrackingMixin {
    @Inject(method = "onSubLevelRemoved", at = @At("RETURN"))
    private void optics$removed(SubLevel ship, SubLevelRemovalReason reason, CallbackInfo callback) {
        if (reason == SubLevelRemovalReason.REMOVED && ship.getLevel() instanceof ServerLevel level)
            MinecraftForge.EVENT_BUS.post(new PortalShipRemoved(level, ship.getUniqueId()));
    }

    @Inject(method = "shouldLoad", at = @At("RETURN"), cancellable = true)
    private void optics$watch(Player player, Vector3dc position, CallbackInfoReturnable<Boolean> result) {
        if (!result.getReturnValueZ() && ShipTracking.watches(player, position)) result.setReturnValue(true);
    }
}
