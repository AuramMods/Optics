package art.arcane.portalforge.api;

/**
 * The animated rim drawn around an opening. A zero amplitude gives a straight edge. A zero speed freezes the
 * wisps in place.
 */
public record PortalEdge(float amplitude, float speed) {
    public static final float MAX_AMPLITUDE = 100F;
    public static final float MAX_SPEED = 8.0F;
    public static final float DEFAULT_AMPLITUDE = 0.16F;
    public static final float DEFAULT_SPEED = 0.65F;
    public static final PortalEdge PLAIN = new PortalEdge(0, DEFAULT_SPEED);
    public static final PortalEdge WISPY = new PortalEdge(DEFAULT_AMPLITUDE, DEFAULT_SPEED);

    public PortalEdge {
        if (!Float.isFinite(amplitude) || amplitude < 0 || amplitude > MAX_AMPLITUDE
            || !Float.isFinite(speed) || speed < 0 || speed > MAX_SPEED) {
            throw new IllegalArgumentException("Use an edge amplitude from 0 to 100 blocks and a speed from 0 to 8.");
        }
    }

    public static PortalEdge wispy(float amplitude, float speed) {
        return new PortalEdge(amplitude, speed);
    }

    public boolean isWispy() {
        return amplitude > 0;
    }
}
