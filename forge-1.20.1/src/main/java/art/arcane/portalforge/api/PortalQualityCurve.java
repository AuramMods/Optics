package art.arcane.portalforge.api;

import java.util.Objects;

/** Three control points in original screen-area fractions. Interpolation uses log screen area. */
public record PortalQualityCurve(Point small, Point medium, Point large) {
    public static final PortalQualityCurve DEFAULT = new PortalQualityCurve(
        new Point(0.0005f, 0.5f, 1f / 3, 1.5f), new Point(0.003f, 0.75f, 0.5f, 0.75f), new Point(0.03f, 1, 1, 0));

    public record Point(float coverage, float density, float ratio, float blur) {
        public Point {
            if (!(coverage > 0 && coverage <= 1 && density > 0 && density <= 1 && ratio > 0 && ratio <= 1
                && blur >= 0 && blur <= 8)) throw new IllegalArgumentException("Coverage, density and ratio must be in (0,1]; blur must be 0..8 internal pixels.");
        }
    }

    public PortalQualityCurve {
        Objects.requireNonNull(small);
        Objects.requireNonNull(medium);
        Objects.requireNonNull(large);
        if (!(small.coverage < medium.coverage && medium.coverage < large.coverage))
            throw new IllegalArgumentException("Coverage points must increase from small to large.");
    }

    public enum Size { SMALL, MEDIUM, LARGE }

    public Point point(Size size) {
        return switch (size) { case SMALL -> small; case MEDIUM -> medium; case LARGE -> large; };
    }

    public PortalQualityCurve withPoint(Size size, Point point) {
        return switch (size) {
            case SMALL -> new PortalQualityCurve(point, medium, large);
            case MEDIUM -> new PortalQualityCurve(small, point, large);
            case LARGE -> new PortalQualityCurve(small, medium, point);
        };
    }

    public Point at(double coverage) {
        if (coverage <= small.coverage) return small;
        if (coverage >= large.coverage) return large;
        var lower = coverage < medium.coverage ? small : medium;
        var upper = coverage < medium.coverage ? medium : large;
        float t = (float) (Math.log(coverage / lower.coverage) / Math.log((double) upper.coverage / lower.coverage));
        return new Point((float) coverage, lower.density + t * (upper.density - lower.density),
            lower.ratio + t * (upper.ratio - lower.ratio), lower.blur + t * (upper.blur - lower.blur));
    }
}
