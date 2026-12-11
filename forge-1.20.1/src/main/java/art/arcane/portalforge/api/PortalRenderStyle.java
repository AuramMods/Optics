package art.arcane.portalforge.api;

import java.util.Objects;

/** Appearance of the destination viewed through one source endpoint or volume. */
public record PortalRenderStyle(Sampling sampling, Filter filter, Cadence cadence, Hold hold, Grade grade, PortalOutline outline,
                                PortalQualityCurve qualityCurve, PortalImageEffects imageEffects, PortalSurface surface, PortalHistory history, PortalPackEffect packEffect) {
    public enum Filter { FILTERED, NEAREST, GAUSSIAN }
    public enum Hold { DEPTH_REPROJECTED, SURFACE_LOCKED }

    /** Density relative to the game's internal viewport, or a grid fixed in the entrance's UV coordinates. */
    public sealed interface Sampling permits Automatic, Density, Grid {}
    public enum Automatic implements Sampling { COVERAGE }
    public record Density(float scale) implements Sampling {
        public Density {
            if (!(scale > 0 && scale <= 1)) throw new IllegalArgumentException("Density must be in (0, 1].");
        }
    }
    public record Grid(int columns, int rows) implements Sampling {
        public Grid {
            if (columns < 1 || rows < 1 || columns > 4096 || rows > 4096)
                throw new IllegalArgumentException("Portal image dimensions must be between 1 and 4096.");
        }
    }

    public sealed interface Cadence permits Rate, MaxFps, FrameRatio {}
    public enum Rate implements Cadence { COVERAGE, EVERY_FRAME }
    /** Average maximum refreshes per second, quantized to whole presentations. */
    public record MaxFps(float hz) implements Cadence {
        public MaxFps {
            if (!(hz > 0 && hz <= 1000)) throw new IllegalArgumentException("Portal FPS must be in (0, 1000].");
        }
    }
    /** Fraction of original game presentations, including when a parent holds the view. */
    public record FrameRatio(float ratio) implements Cadence {
        public FrameRatio {
            if (!(ratio > 0 && ratio <= 1)) throw new IllegalArgumentException("Frame ratio must be in (0, 1].");
        }
    }

    /** RGB tint in sRGB, desaturation from zero to one, and exposure in stops. */
    public record Grade(int rgb, float desaturation, float exposure) {
        public static final Grade IDENTITY = new Grade(0xffffff, 0, 0);
        public Grade {
            if (rgb < 0 || rgb > 0xffffff || !(desaturation >= 0 && desaturation <= 1)
                || !(exposure >= -12 && exposure <= 12))
                throw new IllegalArgumentException("Expected a 24-bit tint, desaturation 0..1 and exposure -12..12.");
        }
    }

    public PortalRenderStyle(Sampling sampling, Filter filter, Cadence cadence, Hold hold, Grade grade) {
        this(sampling, filter, cadence, hold, grade, PortalOutline.SMOOTH);
    }

    public PortalRenderStyle(Sampling sampling, Filter filter, Cadence cadence, Hold hold, Grade grade, PortalOutline outline) {
        this(sampling, filter, cadence, hold, grade, outline, PortalQualityCurve.DEFAULT, PortalImageEffects.CLEAR);
    }

    public PortalRenderStyle(Sampling sampling, Filter filter, Cadence cadence, Hold hold, Grade grade, PortalOutline outline,
                             PortalQualityCurve qualityCurve, PortalImageEffects imageEffects) {
        this(sampling, filter, cadence, hold, grade, outline, qualityCurve, imageEffects, PortalSurface.CLEAR);
    }

    public PortalRenderStyle(Sampling sampling, Filter filter, Cadence cadence, Hold hold, Grade grade, PortalOutline outline,
                             PortalQualityCurve qualityCurve, PortalImageEffects imageEffects, PortalSurface surface) {
        this(sampling, filter, cadence, hold, grade, outline, qualityCurve, imageEffects, surface, PortalHistory.AUTO);
    }

    public PortalRenderStyle(Sampling sampling, Filter filter, Cadence cadence, Hold hold, Grade grade, PortalOutline outline,
                             PortalQualityCurve qualityCurve, PortalImageEffects imageEffects, PortalSurface surface, PortalHistory history) {
        this(sampling, filter, cadence, hold, grade, outline, qualityCurve, imageEffects, surface, history, PortalPackEffect.NONE);
    }

    public PortalRenderStyle {
        Objects.requireNonNull(sampling);
        Objects.requireNonNull(filter);
        Objects.requireNonNull(cadence);
        Objects.requireNonNull(hold);
        Objects.requireNonNull(grade);
        Objects.requireNonNull(outline);
        Objects.requireNonNull(qualityCurve);
        Objects.requireNonNull(imageEffects);
        Objects.requireNonNull(surface);
        Objects.requireNonNull(history);
        Objects.requireNonNull(packEffect);
    }

    public static final PortalRenderStyle ADAPTIVE = new PortalRenderStyle(Automatic.COVERAGE, Filter.FILTERED,
        Rate.COVERAGE, Hold.DEPTH_REPROJECTED, Grade.IDENTITY);
    public static final PortalRenderStyle CLEAR = ADAPTIVE.withSampling(new Density(1)).withCadence(Rate.EVERY_FRAME);

    public static final PortalRenderStyle FROSTED = ADAPTIVE
        .withImageEffects(PortalImageEffects.CLEAR.withBlur(2).withGrazing(45, 80, 3).withHaze(0xc9ddf0, 0.12f))
        .withSurface(new PortalSurface(0.3f, 0.75f, 0.7f, 0x9fb4c9, PortalSurface.Blend.NORMAL));

    public static PortalRenderStyle pixelGrid(int columns, int rows) {
        return new PortalRenderStyle(new Grid(columns, rows), Filter.NEAREST, Rate.EVERY_FRAME, Hold.SURFACE_LOCKED, Grade.IDENTITY);
    }

    public PortalRenderStyle withSampling(Sampling value) {
        return new PortalRenderStyle(value, filter, cadence, hold, grade, outline, qualityCurve, imageEffects, surface, history, packEffect);
    }

    public PortalRenderStyle withFilter(Filter value) {
        return new PortalRenderStyle(sampling, value, cadence, hold, grade, outline, qualityCurve, imageEffects, surface, history, packEffect);
    }

    public PortalRenderStyle withCadence(Cadence value) {
        return new PortalRenderStyle(sampling, filter, value, hold, grade, outline, qualityCurve, imageEffects, surface, history, packEffect);
    }

    public PortalRenderStyle withHold(Hold value) {
        return new PortalRenderStyle(sampling, filter, cadence, value, grade, outline, qualityCurve, imageEffects, surface, history, packEffect);
    }

    public PortalRenderStyle withGrade(Grade value) {
        return new PortalRenderStyle(sampling, filter, cadence, hold, value, outline, qualityCurve, imageEffects, surface, history, packEffect);
    }

    public PortalRenderStyle withOutline(PortalOutline value) {
        return new PortalRenderStyle(sampling, filter, cadence, hold, grade, value, qualityCurve, imageEffects, surface, history, packEffect);
    }

    public PortalRenderStyle withQualityCurve(PortalQualityCurve curve) {
        return new PortalRenderStyle(sampling, filter, cadence, hold, grade, outline, curve, imageEffects, surface, history, packEffect);
    }

    public PortalRenderStyle withImageEffects(PortalImageEffects effects) {
        return new PortalRenderStyle(sampling, filter, cadence, hold, grade, outline, qualityCurve, effects, surface, history, packEffect);
    }

    public PortalRenderStyle withSurface(PortalSurface value) {
        return new PortalRenderStyle(sampling, filter, cadence, hold, grade, outline, qualityCurve, imageEffects, value, history, packEffect);
    }

    public PortalRenderStyle withHistory(PortalHistory value) {
        return new PortalRenderStyle(sampling, filter, cadence, hold, grade, outline, qualityCurve, imageEffects, surface, value, packEffect);
    }
    public PortalRenderStyle withPackEffect(PortalPackEffect value) {
        return new PortalRenderStyle(sampling, filter, cadence, hold, grade, outline, qualityCurve, imageEffects, surface, history, value);
    }
}
