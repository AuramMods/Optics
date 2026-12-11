package art.arcane.portalforge.api;

/** Cross-fade duration and trail half-life in seconds, and motion shutter in capture intervals. */
public record PortalHistory(float fadeSeconds, float trailHalfLife, float shutter, boolean automatic) {
    public PortalHistory(float fadeSeconds, float trailHalfLife, float shutter) {
        this(fadeSeconds, trailHalfLife, shutter, false);
    }

    /** Old saves without a history override adopt this default for rate-limited pixel grids. */
    public static final PortalHistory AUTO = new PortalHistory(0, 0, 0, true);
    private static final PortalHistory PIXEL_FADE = new PortalHistory(0.10F, 0, 0);

    public PortalHistory resolved(PortalRenderStyle style, boolean limited) {
        if (!automatic) return this;
        return limited && style.sampling() instanceof PortalRenderStyle.Grid
            && style.filter() == PortalRenderStyle.Filter.NEAREST ? PIXEL_FADE : NONE;
    }

    public static final PortalHistory NONE = new PortalHistory(0, 0, 0);

    public PortalHistory {
        if (automatic && (fadeSeconds != 0 || trailHalfLife != 0 || shutter != 0))
            throw new IllegalArgumentException("Automatic history cannot also specify custom settings.");
        if (!(fadeSeconds >= 0 && fadeSeconds <= 10 && trailHalfLife >= 0 && trailHalfLife <= 30 && shutter >= 0 && shutter <= 2))
            throw new IllegalArgumentException("Expected a fade of 0..10s, trail half-life of 0..30s and shutter of 0..2 intervals.");
    }

    public boolean enabled() { return fadeSeconds > 0 || trailHalfLife > 0 || shutter > 0; }
}
