package art.arcane.portalforge.mixin;

import com.google.common.collect.ImmutableList;
import net.irisshaders.iris.gl.shader.StandardMacros;
import net.irisshaders.iris.helpers.StringPair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(value = StandardMacros.class, remap = false)
abstract class PortalShaderMacroMixin {
    @Inject(method = "createStandardEnvironmentDefines", at = @At("RETURN"), cancellable = true)
    private static void optics$exposePortalSupport(CallbackInfoReturnable<ImmutableList<StringPair>> callback) {
        callback.setReturnValue(ImmutableList.<StringPair>builder().addAll(callback.getReturnValue())
            .add(new StringPair("AURAM_OPTICS_PORTALS", "1")).add(new StringPair("AURAM_OPTICS_FRAME_CACHE", "1")).build());
    }
}
