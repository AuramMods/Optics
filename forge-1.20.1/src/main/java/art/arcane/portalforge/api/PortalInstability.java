package art.arcane.portalforge.api;

import net.minecraft.resources.ResourceLocation;
import java.util.Objects;

/** A controlling mod's normalized signal. Both sides evaluate the same ramp against level game time. */
public record PortalInstability(ResourceLocation controller, float from, float to, long startTick, int durationTicks) {
    public PortalInstability {
        Objects.requireNonNull(controller);
        if (!(from >= 0 && from <= 1 && to >= 0 && to <= 1) || durationTicks < 0)
            throw new IllegalArgumentException("Instability must be in [0, 1] with non-negative duration.");
    }

    public float at(double gameTime) {
        if (durationTicks == 0) return to;
        double t = Math.max(0, Math.min(1, (gameTime - startTick) / durationTicks));
        return (float) (from + (to - from) * t);
    }
}
