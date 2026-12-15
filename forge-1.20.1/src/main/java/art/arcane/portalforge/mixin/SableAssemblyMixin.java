package art.arcane.portalforge.mixin;

import art.arcane.portalforge.api.PortalShipMove;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.common.MinecraftForge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.HashSet;

@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.api.SubLevelAssemblyHelper", remap = false)
abstract class SableAssemblyMixin {
    @Inject(method = "moveBlocks", at = @At("RETURN"))
    private static void optics$remap(ServerLevel level, SubLevelAssemblyHelper.AssemblyTransform transform,
                                     Iterable<BlockPos> blocks, CallbackInfo callback) {
        var moved = new HashSet<BlockPos>();
        for (var pos : blocks) moved.add(pos.immutable());
        MinecraftForge.EVENT_BUS.post(new PortalShipMove(level, moved, transform::apply, transform.getRotation()));
    }
}
