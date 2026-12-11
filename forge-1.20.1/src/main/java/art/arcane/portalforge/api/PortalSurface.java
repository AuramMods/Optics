package art.arcane.portalforge.api;

import java.util.Objects;

/** A coating on the entrance, evaluated against its immediate parent scene in linear color. */
public record PortalSurface(float strength, float roughness, float fresnel, int fallbackRgb, Blend blend) {
    public enum Blend { NORMAL, ADD, MULTIPLY, SCREEN }
    public static final PortalSurface CLEAR = new PortalSurface(0, 0, 0, 0xffffff, Blend.NORMAL);

    public PortalSurface {
        Objects.requireNonNull(blend);
        if (!(strength >= 0 && strength <= 1 && roughness >= 0 && roughness <= 1 && fresnel >= 0 && fresnel <= 1
            && fallbackRgb >= 0 && fallbackRgb <= 0xffffff))
            throw new IllegalArgumentException("Expected strength, roughness and Fresnel in [0,1] and a 24-bit miss color.");
    }
}
