package art.arcane.portalforge.api;

/** Progress curves for {@link PortalMotion}. Each maps 0 to 0 and 1 to 1. */
public enum PortalEasing {
    LINEAR,
    /** Starts slowly and accelerates. */
    EASE_IN,
    /** Starts quickly and decelerates. */
    EASE_OUT,
    /** Accelerates, then decelerates. */
    EASE_IN_OUT,
    /** A sine-shaped ease in and out, gentler than {@link #EASE_IN_OUT} at the ends. */
    SINE;

    public double apply(double progress) {
        double t = Math.max(0, Math.min(1, progress));
        return switch (this) {
            case LINEAR -> t;
            case EASE_IN -> t * t;
            case EASE_OUT -> 1 - (1 - t) * (1 - t);
            case EASE_IN_OUT -> t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2;
            case SINE -> -(Math.cos(Math.PI * t) - 1) / 2;
        };
    }
}
