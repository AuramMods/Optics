package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalFrame;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.function.Predicate;

final class VesselTransfer {
    interface Change {
        void apply();
        void restore();
    }

    static void commit(List<? extends Change> changes) {
        int index = 0;
        try {
            for (; index < changes.size(); index++) changes.get(index).apply();
        } catch (RuntimeException failure) {
            for (; index >= 0; index--) {
                try {
                    changes.get(index).restore();
                } catch (RuntimeException rollback) {
                    failure.addSuppressed(rollback);
                }
            }
            throw failure;
        }
    }

    static double travel(PortalFrame before, PortalFrame after, AABB bounds) {
        double angle = 2 * Math.acos(Math.min(1, Math.abs(before.rotation().dot(after.rotation()))));
        double radius = bounds.getCenter().distanceTo(before.pivot()) + Math.sqrt(bounds.getXsize() * bounds.getXsize()
            + bounds.getYsize() * bounds.getYsize() + bounds.getZsize() * bounds.getZsize()) * .5;
        return before.center().distanceTo(after.center()) + before.pivot().distanceTo(after.pivot()) + angle * radius;
    }

    static boolean swept(VesselGate gate, PortalFrame before, PortalFrame after, AABB bounds, List<AABB> solids,
                         Predicate<ShipBox> clear) {
        double distance = travel(before, after, bounds);
        if (distance > 64) return false;
        int steps = Math.max(1, (int) Math.ceil(distance / .375));
        for (int step = 0; step <= steps; step++) {
            var pose = before.interpolate(after, step / (double) steps);
            var mapped = VesselGate.map(gate.mapping(), pose);
            double margin = .5 * distance / steps;
            for (var solid : solids) {
                var box = ShipBox.world(solid, pose);
                var destination = ShipBox.world(solid, mapped);
                if (!gate.source().fits(box) || !gate.target().fits(destination)) return false;
                var swept = new ShipBox(destination.center(), destination.half().add(margin, margin, margin),
                    destination.right(), destination.up(), destination.forward());
                if (!clear.test(swept)) return false;
            }
        }
        return !solids.isEmpty();
    }

    static Vec3 clippedVelocity(Vec3 velocity, Vec3 normal) {
        return velocity.subtract(normal.scale(Math.min(0, velocity.dot(normal))));
    }
}
