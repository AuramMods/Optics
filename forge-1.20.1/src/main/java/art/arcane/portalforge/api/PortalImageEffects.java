package art.arcane.portalforge.api;

/** Spatial projection effects. Radii use internal pixels and incidence angles use degrees from face-on. */
public record PortalImageEffects(float blur, float grazingStart, float grazingEnd, float grazingBlur,
                                 int hazeRgb, float haze, float warp, float instabilityWarp, float warpHz) {
    public static final PortalImageEffects CLEAR = new PortalImageEffects(0, 45, 80, 0, 0xffffff, 0, 0, 0, 1);

    public PortalImageEffects {
        if (!(blur >= 0 && blur <= 8 && grazingStart >= 0 && grazingStart < grazingEnd && grazingEnd <= 90
            && grazingBlur >= 0 && grazingBlur <= 8 && hazeRgb >= 0 && hazeRgb <= 0xffffff && haze >= 0 && haze <= 1
            && warp >= 0 && warp <= 32 && instabilityWarp >= 0 && instabilityWarp <= 32 && warpHz >= 0 && warpHz <= 20))
            throw new IllegalArgumentException("Invalid blur, grazing angles, haze or warp settings.");
    }

    public PortalImageEffects withBlur(float pixels) {
        return new PortalImageEffects(pixels, grazingStart, grazingEnd, grazingBlur, hazeRgb, haze, warp, instabilityWarp, warpHz);
    }
    public PortalImageEffects withGrazing(float start, float end, float pixels) {
        return new PortalImageEffects(blur, start, end, pixels, hazeRgb, haze, warp, instabilityWarp, warpHz);
    }
    public PortalImageEffects withHaze(int rgb, float strength) {
        return new PortalImageEffects(blur, grazingStart, grazingEnd, grazingBlur, rgb, strength, warp, instabilityWarp, warpHz);
    }
    public PortalImageEffects withWarp(float pixels, float unstablePixels, float hz) {
        return new PortalImageEffects(blur, grazingStart, grazingEnd, grazingBlur, hazeRgb, haze, pixels, unstablePixels, hz);
    }
}
