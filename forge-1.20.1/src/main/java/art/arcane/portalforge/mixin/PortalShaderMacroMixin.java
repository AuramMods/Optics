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
        var defines = ImmutableList.<StringPair>builder().addAll(callback.getReturnValue())
            .add(new StringPair("AURAM_OPTICS_PORTALS", "1")).add(new StringPair("AURAM_OPTICS_FRAME_CACHE", "1")).add(new StringPair("AURAM_OPTICS_SAMPLE_GRID", "1"))
            .add(new StringPair("AURAM_OPTICS_DISCONNECTED_SURFACE", "1"))
            .add(new StringPair("AURAM_OPTICS_HISTORY_FX", "1")).add(new StringPair("AURAM_OPTICS_VOLUME_GRID", "1"));
        if (Boolean.getBoolean("optics.portal.lightingProbe")) defines.add(new StringPair("OPTICS_LIGHTING_PROBE", "1"));
        if (Boolean.getBoolean("optics.portal.captureTrafficProbe")) defines.add(new StringPair("OPTICS_CAPTURE_TRAFFIC_PROBE", "1"));
        callback.setReturnValue(defines.build());
    }
}
