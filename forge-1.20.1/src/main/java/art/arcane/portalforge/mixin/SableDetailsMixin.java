package art.arcane.portalforge.mixin;

import art.arcane.portalforge.VesselRenderer;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.render.dispatcher.SubLevelRenderDispatcher;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.render.dispatcher.VanillaSubLevelRenderDispatcher", remap = false)
abstract class SableDetailsMixin {
    @ModifyVariable(method = "renderBlockEntities(Ljava/lang/Iterable;Ldev/ryanhcode/sable/sublevel/render/dispatcher/SubLevelRenderDispatcher$BlockEntityRenderer;DDDFLorg/joml/Matrix4fc;)V",
        at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private Iterable<ClientSubLevel> optics$details(Iterable<ClientSubLevel> original, Iterable<ClientSubLevel> ships,
        SubLevelRenderDispatcher.BlockEntityRenderer renderer, double cameraX, double cameraY, double cameraZ,
        float partial, Matrix4fc view) {
        return VesselRenderer.details(original, new Vec3(cameraX, cameraY, cameraZ), partial, view);
    }
}
