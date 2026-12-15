package art.arcane.portalforge.mixin;

import art.arcane.portalforge.VesselShader;
import art.arcane.portalforge.api.PortalShips;
import com.mojang.blaze3d.shaders.Program;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.List;

@Mixin(Program.class)
abstract class VesselShaderMixin {
    @ModifyArg(method = {"compileShaderInternal", "m_166612_"}, at = @At(value = "INVOKE",
        target = "Lcom/mojang/blaze3d/platform/GlStateManager;glShaderSource(ILjava/util/List;)V"), index = 1, remap = false)
    private static List<String> optics$clipShips(List<String> parts) {
        return PortalShips.available() ? VesselShader.withCut(parts) : parts;
    }
}
