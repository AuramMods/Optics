package art.arcane.portalforge.api;

import art.arcane.optics.shape.ShapeDescriptor;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Objects;

/**
 * The outline of an opening, in the opening's own plane. Both ends of a pair share it, and the server uses it to
 * decide whether a player fits through.
 *
 * <p>Shapes are written in the Optics shape grammar, the same text {@code /optics shape} accepts. The factories
 * here produce that text, so {@code PortalShape.circle().union(PortalShape.rectangle(2, 0.6)).rotated(45)} and
 * {@code PortalShape.parse("((circle)+(rectangle(2,0.6)))@rotate(45)")} describe the same outline. Coordinates use
 * the unit square {@code -1..1} on both axes, and the shape is fitted to the opening's size. U runs along the
 * opening's width and V points up.
 */
public final class PortalShape {
    public static final PortalShape FULL = new PortalShape("full");

    /** How the unit shape is fitted to an opening whose width and height differ. */
    public enum Fit {
        /** Keep the aspect ratio and fit inside the opening. */
        CONTAIN,
        /** Keep the aspect ratio and fill the opening, cropping the excess. */
        COVER,
        /** Stretch to the opening's width and height. */
        STRETCH
    }

    private final String text;

    private PortalShape(String text) {
        this.text = ShapeDescriptor.parse(Objects.requireNonNull(text, "text")).format();
    }

    /** Parses shape grammar text. Throws {@link IllegalArgumentException} with the failing position. */
    public static PortalShape parse(String text) {
        return new PortalShape(text);
    }

    public static PortalShape rectangle(double width, double height) {
        return new PortalShape("rectangle(" + number(width) + "," + number(height) + ")");
    }

    public static PortalShape rounded(double width, double height, double radius) {
        return new PortalShape("rounded(" + number(width) + "," + number(height) + "," + number(radius) + ")");
    }

    public static PortalShape circle() {
        return new PortalShape("circle");
    }

    public static PortalShape ellipse(double radiusU, double radiusV) {
        return new PortalShape("ellipse(" + number(radiusU) + "," + number(radiusV) + ")");
    }

    public static PortalShape ring(double outer, double inner) {
        return new PortalShape("ring(" + number(outer) + "," + number(inner) + ")");
    }

    public static PortalShape polygon(int sides) {
        return new PortalShape("polygon(" + sides + ")");
    }

    public static PortalShape star(int points, double outer, double inner) {
        return new PortalShape("star(" + points + "," + number(outer) + "," + number(inner) + ")");
    }

    public static PortalShape heart() {
        return new PortalShape("heart");
    }

    public PortalShape union(PortalShape other) {
        return combine('+', other);
    }

    public PortalShape intersect(PortalShape other) {
        return combine('&', other);
    }

    public PortalShape subtract(PortalShape other) {
        return combine('-', other);
    }

    /** Rotates the outline within the opening's plane. To turn the whole endpoint, use a {@link PortalPlacement} roll. */
    public PortalShape rotated(double degrees) {
        return modify("rotate(" + number(degrees) + ")");
    }

    public PortalShape scaled(double factorU, double factorV) {
        return modify("scale(" + number(factorU) + "," + number(factorV) + ")");
    }

    public PortalShape offset(double u, double v) {
        return modify("offset(" + number(u) + "," + number(v) + ")");
    }

    /** Slants the outline: each point moves along U by {@code shear} times its V. */
    public PortalShape sheared(double shear) {
        return transformed(1, shear, 0, 1, 0, 0);
    }

    /** Applies {@code u' = a*u + b*v + tu} and {@code v' = c*u + d*v + tv}. */
    public PortalShape transformed(double a, double b, double c, double d, double tu, double tv) {
        return modify("transform(" + number(a) + "," + number(b) + "," + number(c) + "," + number(d) + ","
            + number(tu) + "," + number(tv) + ")");
    }

    public PortalShape flippedU() {
        return modify("flipu");
    }

    public PortalShape flippedV() {
        return modify("flipv");
    }

    /** Chooses how the shape fills an opening. Apply it last: a fitted shape cannot be combined further. */
    public PortalShape fit(Fit fit) {
        return modify("fit(" + fit.name().toLowerCase(Locale.ROOT) + ")");
    }

    public boolean isFull() {
        return text.equals(FULL.text);
    }

    /** The canonical shape grammar text. */
    public String descriptor() {
        return text;
    }

    private PortalShape combine(char operator, PortalShape other) {
        return new PortalShape("(" + text + ")" + operator + "(" + other.text + ")");
    }

    private PortalShape modify(String modifier) {
        return new PortalShape("(" + text + ")@" + modifier);
    }

    private static String number(double value) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Shape values must be finite.");
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof PortalShape shape && shape.text.equals(text);
    }

    @Override
    public int hashCode() {
        return text.hashCode();
    }

    @Override
    public String toString() {
        return text;
    }
}
