package art.arcane.optics.render;

/** Density and refresh are expressed relative to the original game viewport and presentation clock. */
public record PortalSampling(double density, double ratio, double maximumHz, double blur) {
    public static final PortalSampling NATIVE = new PortalSampling(1, 1, Double.POSITIVE_INFINITY, 0);

    /** Estimate jitter-free screen coverage once on reveal. Keep the reference until area changes appreciably. */
    public static double stableCoverage(double measured, double previous) {
        return previous > 0 && measured >= previous * 0.90 && measured <= previous * 1.10 ? previous : measured;
    }

    public static PortalSampling adaptive(double coverage) {
        if (coverage >= 0.03) return NATIVE;
        double t;
        if (coverage <= 0.003) {
            t = Math.clamp(Math.log(Math.max(0.0005, coverage) / 0.0005) / Math.log(6), 0, 1);
            return new PortalSampling(0.5 + 0.25 * t, (2 + t) / 6, Double.POSITIVE_INFINITY, 1.5 - 0.75 * t);
        }
        t = Math.log(coverage / 0.003) / Math.log(10);
        return new PortalSampling(0.75 + 0.25 * t, 0.5 + 0.5 * t, Double.POSITIVE_INFINITY, 0.75 * (1 - t));
    }

    public PortalSampling within(PortalSampling parent) {
        return new PortalSampling(Math.min(density, parent.density), Math.min(ratio, parent.ratio),
            Math.min(maximumHz, parent.maximumHz), Math.max(blur, parent.blur));
    }

    /** Additional filter radius needed when the parent's reconstruction already contributes variance. */
    public double additionalBlur(PortalSampling parent) {
        return Math.sqrt(Math.max(0, blur * blur - parent.blur * parent.blur));
    }
}
