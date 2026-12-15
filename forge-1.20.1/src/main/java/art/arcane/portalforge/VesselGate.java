package art.arcane.portalforge;

import art.arcane.optics.shape.PlaneShape;
import art.arcane.portalforge.api.AuthoredPortal;
import art.arcane.portalforge.api.BlueprintIntersection;
import art.arcane.portalforge.api.PortalFrame;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

record VesselGate(Face source, Face target, PortalFrame mapping) {
    static Vec3 vec(Vector3dc value) { return new Vec3(value.x(), value.y(), value.z()); }

    static List<VesselGate> collect(ServerLevel level) {
        var store = PortalStore.get(level.getServer());
        var world = level.dimension().location();
        double time = PortalStore.time(level.getServer());
        var result = new ArrayList<VesselGate>();
        for (var pair : store.pairs()) {
            if (pair.mirror() || pair.faceBound() || PortalBoarding.backed(level.getServer(), pair)) continue;
            var first = pair.first();
            var second = pair.second();
            if (!first.opening().dimension().equals(world) || !second.opening().dimension().equals(world)
                || first.opening().mount() != null || second.opening().mount() != null
                || first.motion().movingAt(time) || second.motion().movingAt(time)) continue;
            add(result, new Face(first, PortalPose.of(first, time), store.registry().get(first.id()).planeShape(), null),
                new Face(second, PortalPose.of(second, time), store.registry().get(second.id()).planeShape(), null));
        }
        for (var first : store.authored()) {
            if (first.peer() == null || first.id().compareTo(first.peer()) >= 0 || !eligible(first, level)) continue;
            var second = store.authored(first.peer());
            if (second == null || !first.id().equals(second.peer()) || !eligible(second, level)) continue;
            add(result, Face.workshop(first), Face.workshop(second));
        }
        return List.copyOf(result);
    }

    private static boolean eligible(AuthoredPortal portal, ServerLevel level) {
        return portal.kind() == AuthoredPortal.Kind.PORTAL && portal.traversal() && portal.mount() == null
            && portal.pose().dimension().equals(level.dimension()) && portal.blueprint().planar()
            && !OpticsPortals.workshop().carry.holding(portal.id());
    }

    private static void add(List<VesselGate> result, Face first, Face second) {
        if (first.width != second.width || first.height != second.height) return;
        result.add(between(first, second));
        result.add(between(second, first));
    }

    static VesselGate between(Face from, Face to) {
        var link = PortalPose.link(from.end, from.pose, to.end, to.pose, true);
        if (link.mirror() || Math.abs(link.scale() - 1) > 1e-7 || link.rotation().determinant() < .999999)
            throw new IllegalArgumentException("A vessel requires a rigid portal link");
        var rotation = link.rotation().getNormalizedRotation(new Quaterniond());
        return new VesselGate(from, to, new PortalFrame(vec(link.point(from.center.x, from.center.y, from.center.z)),
            rotation, from.center, Vec3.ZERO, Vec3.ZERO));
    }

    static PortalFrame map(PortalFrame mapping, PortalFrame body) {
        return new PortalFrame(mapping.world(body.center()), mapping.rotation().mul(body.rotation()), body.pivot(),
            mapping.worldVector(body.linearPerTick()), mapping.worldVector(body.angularPerTick()));
    }

    boolean fits(PortalFrame body, AABB local) {
        return source.fits(ShipBox.world(local, body)) && target.fits(ShipBox.world(local, map(mapping, body)));
    }

    record Span(double min, double max) {
        double middle() { return (min + max) * .5; }
        Span union(Span other) { return new Span(Math.min(min, other.min), Math.max(max, other.max)); }
        Span sided(int side) { return side > 0 ? this : new Span(-max, -min); }
        boolean straddles() { return min <= 0 && max >= 0; }
        boolean enters(Span next) { return min > 0 && next.min <= 0 || straddles() && next.middle() < middle(); }
        boolean handoff(Span next, boolean returning) {
            double threshold = returning ? -.125 : 0;
            return middle() >= threshold && next.middle() <= threshold && next.middle() < middle();
        }
    }

    static final class Face {
        final PortalPair.End end;
        final UUID id;
        final PortalPose pose;
        final Vec3 center, normal, right, up;
        final double width, height;
        private final PlaneShape shape;
        private final AuthoredPortal workshop;
        private final List<art.arcane.optics.shape.Outline> outlines;

        Face(PortalPair.End end, PortalPose pose, PlaneShape shape, AuthoredPortal workshop) {
            this.end = end;
            this.pose = pose;
            this.id = end.id();
            center = vec(pose.center);
            normal = vec(pose.normal);
            right = vec(pose.tangent);
            up = vec(pose.up);
            width = pose.halfWidth;
            height = pose.halfHeight;
            this.shape = shape;
            this.workshop = workshop;
            outlines = shape == null || shape.isFull() ? List.of() : shape.outlines(.005);
        }

        static Face workshop(AuthoredPortal portal) {
            var end = WorkshopView.endpoint(portal);
            return new Face(end, PortalPose.of(end, 0), null, portal);
        }

        Span span(ShipBox part) {
            double distance = normal.dot(part.center().subtract(center));
            double reach = part.radius(normal);
            return new Span(distance - reach, distance + reach);
        }

        boolean near(ShipBox part, double margin) {
            var delta = part.center().subtract(center);
            return Math.abs(delta.dot(normal)) <= part.radius(normal) + margin
                && Math.abs(delta.dot(right)) <= part.radius(right) + width + margin
                && Math.abs(delta.dot(up)) <= part.radius(up) + height + margin;
        }

        boolean aligned(ShipBox part, double travel) {
            var delta = part.center().subtract(center);
            return Math.abs(delta.dot(normal)) <= part.radius(normal) + 12 + travel
                && Math.abs(delta.dot(right)) < part.radius(right) + width + travel
                && Math.abs(delta.dot(up)) < part.radius(up) + height + travel;
        }

        boolean fits(ShipBox part) {
            var delta = part.center().subtract(center);
            double column = delta.dot(right) + width, row = delta.dot(up) + height;
            double horizontal = part.radius(right) + .005, vertical = part.radius(up) + .005;
            double left = column - horizontal, bottom = row - vertical;
            double far = column + horizontal, top = row + vertical;
            if (left < 0 || bottom < 0 || far >= 2 * width || top >= 2 * height) return false;
            if (shape != null && shape.isFull()) return true;
            if (!open(left, bottom) || !open(far, bottom) || !open(left, top) || !open(far, top)) return false;
            for (var outline : outlines) {
                for (int index = 0, previous = outline.size() - 1; index < outline.size(); previous = index++) {
                    if (intersects(outline.u(previous), outline.v(previous), outline.u(index), outline.v(index), left, bottom, far, top)) return false;
                }
            }
            return true;
        }

        private boolean open(double column, double row) {
            if (shape != null) return shape.contains(column, row);
            var point = center.add(right.scale(column - width)).add(up.scale(row - height));
            var blueprint = workshop.blueprint();
            var placement = workshop.pose();
            return BlueprintIntersection.first(blueprint, placement.localPoint(blueprint, point.add(normal)),
                placement.localPoint(blueprint, point.subtract(normal))) != null;
        }

        private static boolean intersects(double startU, double startV, double endU, double endV,
                                          double left, double bottom, double right, double top) {
            if (Math.max(startU, endU) < left || Math.min(startU, endU) > right
                || Math.max(startV, endV) < bottom || Math.min(startV, endV) > top) return false;
            double tangentU = endU - startU, tangentV = endV - startV;
            double signed = (left + right - 2 * startU) * tangentV - (bottom + top - 2 * startV) * tangentU;
            return Math.abs(signed) <= (right - left) * Math.abs(tangentV) + (top - bottom) * Math.abs(tangentU);
        }
    }
}
