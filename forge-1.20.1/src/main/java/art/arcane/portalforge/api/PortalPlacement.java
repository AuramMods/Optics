package art.arcane.portalforge.api;

/**
 * Where an endpoint sits relative to its block-aligned opening.
 *
 * <p>The opening's center is the pivot. {@code roll} spins the opening clockwise in its own plane as seen from
 * the side its facing points to. {@code pitch} then tilts it about its horizontal edge; a positive pitch turns the
 * facing downward, as in Minecraft's camera pitch, so {@code pitch = 90} on a south-facing opening makes a ceiling
 * portal and {@code pitch = -90} a floor portal. {@code yaw} turns the result about the world's vertical axis in
 * Minecraft's yaw direction, so positive yaw turns south toward west. The offset, in blocks, is applied last.
 *
 * <p>Angles are in degrees and may exceed one turn, which lets an animation spin several times.
 */
public record PortalPlacement(double x, double y, double z, float yaw, float pitch, float roll) {
    /** The largest offset on each axis, in blocks. Re-anchor with {@link PortalService#move} to go further. */
    public static final double MAX_OFFSET = 16.0;
    /** The largest magnitude of each angle, in degrees. */
    public static final float MAX_ANGLE = 36_000.0F;
    public static final PortalPlacement IDENTITY = new PortalPlacement(0, 0, 0, 0, 0, 0);

    public PortalPlacement {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
            || Math.abs(x) > MAX_OFFSET || Math.abs(y) > MAX_OFFSET || Math.abs(z) > MAX_OFFSET) {
            throw new IllegalArgumentException("Keep each portal offset within " + (int) MAX_OFFSET + " blocks of its opening.");
        }
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch) || !Float.isFinite(roll)
            || Math.abs(yaw) > MAX_ANGLE || Math.abs(pitch) > MAX_ANGLE || Math.abs(roll) > MAX_ANGLE) {
            throw new IllegalArgumentException("Portal angles must be finite and within " + (int) MAX_ANGLE + " degrees.");
        }
        // Normalize negative zero so equal placements compare equal and encode identically.
        x += 0.0;
        y += 0.0;
        z += 0.0;
        yaw += 0.0F;
        pitch += 0.0F;
        roll += 0.0F;
    }

    public static PortalPlacement offset(double x, double y, double z) {
        return new PortalPlacement(x, y, z, 0, 0, 0);
    }

    public static PortalPlacement rotation(float yaw, float pitch, float roll) {
        return new PortalPlacement(0, 0, 0, yaw, pitch, roll);
    }

    public PortalPlacement withOffset(double x, double y, double z) {
        return new PortalPlacement(x, y, z, yaw, pitch, roll);
    }

    public PortalPlacement withRotation(float yaw, float pitch, float roll) {
        return new PortalPlacement(x, y, z, yaw, pitch, roll);
    }

    public boolean isIdentity() {
        return equals(IDENTITY);
    }

    /** Component-wise interpolation. Angles interpolate linearly, so 0 to 720 degrees spins twice. */
    public PortalPlacement lerp(PortalPlacement to, double progress) {
        if (progress <= 0) return this;
        if (progress >= 1) return to;
        float p = (float) progress;
        return new PortalPlacement(x + (to.x - x) * progress, y + (to.y - y) * progress, z + (to.z - z) * progress,
            yaw + (to.yaw - yaw) * p, pitch + (to.pitch - pitch) * p, roll + (to.roll - roll) * p);
    }
}
