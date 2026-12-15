package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalFrame;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

record ShipBox(Vec3 center, Vec3 half, Vec3 right, Vec3 up, Vec3 forward) {
    private static final Vec3 EAST = new Vec3(1, 0, 0);
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private static final Vec3 SOUTH = new Vec3(0, 0, 1);

    static ShipBox local(AABB box, PortalFrame frame, Vec3 storage) {
        return new ShipBox(frame.local(box.getCenter()).add(storage), half(box), frame.localVector(EAST),
            frame.localVector(UP), frame.localVector(SOUTH));
    }

    static ShipBox world(AABB local, PortalFrame frame) {
        return new ShipBox(frame.world(local.getCenter()), half(local), frame.worldVector(EAST),
            frame.worldVector(UP), frame.worldVector(SOUTH));
    }

    private static Vec3 half(AABB box) { return new Vec3(box.getXsize() * .5, box.getYsize() * .5, box.getZsize() * .5); }

    double radius(Vec3 axis) {
        return Math.abs(right.dot(axis)) * half.x + Math.abs(up.dot(axis)) * half.y + Math.abs(forward.dot(axis)) * half.z;
    }

    AABB bounds() {
        return AABB.ofSize(center, 2 * radius(EAST), 2 * radius(UP), 2 * radius(SOUTH));
    }

    boolean intersects(AABB other) {
        if (!bounds().intersects(other)) return false;
        var delta = center.subtract(other.getCenter());
        var extents = half(other);
        return overlaps(delta, extents, right) && overlaps(delta, extents, up) && overlaps(delta, extents, forward);
    }

    private boolean overlaps(Vec3 delta, Vec3 extents, Vec3 axis) {
        return !separated(delta, extents, axis) && !separated(delta, extents, axis.cross(EAST))
            && !separated(delta, extents, axis.cross(UP)) && !separated(delta, extents, axis.cross(SOUTH));
    }

    private boolean separated(Vec3 delta, Vec3 extents, Vec3 axis) {
        if (axis.lengthSqr() < 1e-16) return false;
        double total = radius(axis) + Math.abs(axis.x) * extents.x + Math.abs(axis.y) * extents.y + Math.abs(axis.z) * extents.z;
        return Math.abs(delta.dot(axis)) >= total - 1e-8 * axis.length();
    }
}
