package art.arcane.portalforge.mixin;

import art.arcane.portalforge.VesselTraffic;
import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintHandle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline", remap = false)
abstract class SableJointMixin {
    @Inject(method = "addConstraint", at = @At("RETURN"))
    private void optics$joint(PhysicsPipelineBody first, PhysicsPipelineBody second, PhysicsConstraintConfiguration<?> configuration,
                              CallbackInfoReturnable<PhysicsConstraintHandle> callback) {
        VesselTraffic.joint(first, second, callback.getReturnValue());
    }
}
