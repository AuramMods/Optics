package art.arcane.portalforge.api;

/** Cross-fade duration and trail half-life in seconds, and motion shutter in capture intervals. */
public record PortalHistory(float fadeSeconds, float trailHalfLife, float shutter) {
    public static final PortalHistory NONE = new PortalHistory(0, 0, 0);

    public PortalHistory {
        if (!(fadeSeconds >= 0 && fadeSeconds <= 10 && trailHalfLife >= 0 && trailHalfLife <= 30 && shutter >= 0 && shutter <= 2))
            throw new IllegalArgumentException("Expected a fade of 0..10s, trail half-life of 0..30s and shutter of 0..2 intervals.");
    }

    public boolean enabled() { return fadeSeconds > 0 || trailHalfLife > 0 || shutter > 0; }
}
