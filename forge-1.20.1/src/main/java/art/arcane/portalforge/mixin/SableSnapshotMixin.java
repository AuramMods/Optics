package art.arcane.portalforge.mixin;

import art.arcane.portalforge.ClientTransit;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.network.packets.PacketReceiveMode;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.network.client.ClientSableInterpolationState", remap = false)
abstract class SableSnapshotMixin {
    @Inject(method = "receiveSnapshot", at = @At("HEAD"), cancellable = true)
    private void optics$discardOld(ClientSubLevel ship, int tick, Pose3dc pose, PacketReceiveMode mode, CallbackInfo callback) {
        var next = pose.position();
        var last = ship.logicalPose().position();
        if (!ClientTransit.snapshot(ship.getUniqueId(), tick, new Vec3(next.x(), next.y(), next.z()),
            new Vec3(last.x(), last.y(), last.z()))) callback.cancel();
    }
}
