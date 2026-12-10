package art.arcane.portalforge.mixin;

import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shaderpack.materialmap.NamespacedId;
import net.irisshaders.iris.shaderpack.include.AbsolutePackPath;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;
import java.util.function.Function;

@Pseudo
@Mixin(value = ShaderPack.class, remap = false)
public interface BlissShaderPackDimensions {
    @Accessor("dimensionMap")
    Map<NamespacedId, String> optics$dimensionMap();

    @Accessor("sourceProvider")
    Function<AbsolutePackPath, String> optics$sourceProvider();
}
