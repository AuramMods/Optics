package art.arcane.optics.render;

/** Whole-view capture pacing against the original game's presentation count and monotonic clock. */
public final class PortalRefreshClock {
    private static final double EPSILON = 1.0e-7;
    private long observed = Long.MIN_VALUE;
    private long published = Long.MIN_VALUE;
    private long previousTime;
    private double frameCredit = 1;
    private double timeCredit = 1;

    /**
     * May be queried multiple times in a presentation. A skipped ancestor may leave gaps in frame numbers.
     * Pass 1 for full frame rate and positive infinity for no Hz cap. Only a published capture consumes credit.
     */
    public boolean due(long presentation, long nanos, double ratio, double maximumHz) {
        if (!(ratio > 0 && ratio <= 1 && maximumHz > 0)) throw new IllegalArgumentException("Invalid capture cadence");
        if (observed != Long.MIN_VALUE && presentation < observed) throw new IllegalArgumentException("Presentation moved backwards");
        if (observed != presentation) {
            if (observed != Long.MIN_VALUE) {
                frameCredit = accrue(frameCredit, (presentation - observed) * ratio);
                timeCredit = Double.isInfinite(maximumHz) ? 1 : accrue(timeCredit, Math.max(0, nanos - previousTime) * 1e-9 * maximumHz);
            }
            observed = presentation;
            previousTime = nanos;
        }
        return published != presentation && frameCredit >= 1 - EPSILON && timeCredit >= 1 - EPSILON;
    }

    /** Call at the frame boundary that makes the completed capture visible. */
    public void publish(long presentation) {
        if (observed != presentation || published == presentation) throw new IllegalStateException("Unexpected capture publication");
        frameCredit = Math.max(0, frameCredit - 1);
        timeCredit = Math.max(0, timeCredit - 1);
        published = presentation;
    }

    private static double accrue(double balance, double earned) {
        double total = balance + earned;
        return total < 2 ? total : 1 + (total - Math.floor(total));
    }
}
