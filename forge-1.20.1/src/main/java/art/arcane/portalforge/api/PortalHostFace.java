package art.arcane.portalforge.api;

import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import java.util.Objects;

/** The block type and outward face at the endpoint's anchor position. */
public record PortalHostFace(ResourceLocation block, Direction face) {
    public PortalHostFace {
        Objects.requireNonNull(block);
        Objects.requireNonNull(face);
    }
}
