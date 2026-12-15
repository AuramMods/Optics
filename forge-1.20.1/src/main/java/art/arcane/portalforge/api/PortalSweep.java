package art.arcane.portalforge.api;

import net.minecraft.world.phys.Vec3;

public record PortalSweep(PortalFrame previous, PortalFrame current, Vec3 start, Vec3 end, int steps) {
    public PortalSweep(PortalFrame previous, PortalFrame current, Vec3 start, Vec3 end) {
        this(previous, current, start, end, steps(previous, current, start, end));
    }

    private static int steps(PortalFrame previous, PortalFrame current, Vec3 start, Vec3 end) {
        if (previous == null || current == null) return 1;
        double angle = 2 * Math.acos(Math.min(1, Math.abs(previous.rotation().dot(current.rotation()))));
        double radius = Math.max(start.distanceTo(previous.center()), end.distanceTo(current.center()));
        double motion = start.subtract(previous.center()).distanceTo(end.subtract(current.center()));
        return Math.clamp((int) Math.ceil(Math.sqrt((radius * angle * angle + 2 * angle * motion) / .016)), 1, 64);
    }

    public Vec3 at(int step) {
        if (step == steps) return end;
        double progress = step / (double) steps;
        var point = start.lerp(end, progress);
        if (previous == null || current == null) return point;
        return current.world(previous.interpolate(current, progress).local(point));
    }

    public double fraction(int step, double within) { return (step - 1 + within) / steps; }
}
