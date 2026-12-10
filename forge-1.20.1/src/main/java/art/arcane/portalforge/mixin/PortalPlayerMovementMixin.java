package art.arcane.portalforge.mixin;

import art.arcane.portalforge.PortalTraversal;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class PortalPlayerMovementMixin {
    @Unique private Vec3 optics$moveStart;

    // LegacyForge runs Mojang names in development and SRG names in the production jar.
    @Inject(method = {"handleMovePlayer", "m_7185_"}, at = @At("HEAD"), remap = false)
    private void optics$beforePlayerMove(ServerboundMovePlayerPacket packet, CallbackInfo ci) {
        var player = ((ServerGamePacketListenerImpl) (Object) this).player;
        if (player.server.isSameThread() && packet.hasPosition()) optics$moveStart = player.position();
    }

    @Inject(method = {"handleMovePlayer", "m_7185_"}, at = @At("RETURN"), remap = false)
    private void optics$afterPlayerMove(ServerboundMovePlayerPacket packet, CallbackInfo ci) {
        var start = optics$moveStart;
        if (start == null) return;
        optics$moveStart = null;
        PortalTraversal.afterMove(((ServerGamePacketListenerImpl) (Object) this).player, start);
    }
}
