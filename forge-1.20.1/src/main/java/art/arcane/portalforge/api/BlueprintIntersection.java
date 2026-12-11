package art.arcane.portalforge.api;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** First actual surface crossed by a segment in the marker box's local coordinate system. */
public record BlueprintIntersection(double fraction, Vec3 normal) {
    public static BlueprintIntersection first(PortalBlueprint b, Vec3 start, Vec3 end) {
        var delta = end.subtract(start);
        if (delta.lengthSqr() < 1e-20) return null;
        var cells = b.markers();
        if (b.planar()) {
            var axis = b.front().getAxis();
            if (Math.abs(delta.get(axis)) < 1e-12) return null;
            double t = (0.5 - start.get(axis)) / delta.get(axis);
            if (t < 0 || t > 1) return null;
            var p = start.add(delta.scale(t));
            if (b.ellipsoid() != null ? b.ellipsoid().squaredRadius(p) > 1 + 1e-10
                : p.x < 0 || p.y < 0 || p.z < 0 || p.x > cells.sizeX() || p.y > cells.sizeY() || p.z > cells.sizeZ())
                return null;
            return new BlueprintIntersection(t, Vec3.atLowerCornerOf(b.front().getNormal()));
        }
        if (b.ellipsoid() != null) {
            var e = b.ellipsoid();
            var d = e.unitVector(delta);
            var o = e.unitVector(start.subtract(e.center()));
            double a = d.lengthSqr(), h = o.dot(d), c = o.lengthSqr() - 1;
            double disc = h*h - a*c;
            if (disc < 0) return null;
            double root = Math.sqrt(disc);
            double t = (-h-root)/a;
            if (t < 0) t = (-h+root)/a;
            if (t < 0 || t > 1) return null;
            return new BlueprintIntersection(t, e.normal(start.add(delta.scale(t))));
        }
        if (b.shape() == PortalBlueprint.Shape.SMOOTH_VOLUMETRIC) {
            // Most player movement misses entirely. Avoid building or walking a distant hull for those segments.
            if (Math.max(start.x,end.x) < 0 || Math.min(start.x,end.x) > cells.sizeX()
                || Math.max(start.y,end.y) < 0 || Math.min(start.y,end.y) > cells.sizeY()
                || Math.max(start.z,end.z) < 0 || Math.min(start.z,end.z) > cells.sizeZ()) return null;
            return b.smoothSurface().first(start,end);
        }
        BlueprintIntersection best = null;
        var epsilon = delta.normalize().scale(1e-7);
        boolean sparse = b.shape() == PortalBlueprint.Shape.VOLUMETRIC;
        for (var axis : Direction.Axis.values()) {
            double step = delta.get(axis);
            if (Math.abs(step) < 1e-12) continue;
            int length = axis.choose(cells.sizeX(), cells.sizeY(), cells.sizeZ());
            for (int plane = 0; plane <= length; plane += sparse ? 1 : length) {
                double t = (plane - start.get(axis)) / step;
                if (t < 0 || t > 1 || best != null && t >= best.fraction) continue;
                var hit = start.add(delta.scale(t));
                boolean before = inside(cells, hit.subtract(epsilon), sparse);
                boolean after = inside(cells, hit.add(epsilon), sparse);
                if (before == after) continue;
                var normal = Direction.fromAxisAndDirection(axis, (step > 0) == before
                    ? Direction.AxisDirection.POSITIVE : Direction.AxisDirection.NEGATIVE);
                best = new BlueprintIntersection(t, Vec3.atLowerCornerOf(normal.getNormal()));
            }
        }
        return best;
    }

    private static boolean inside(PortalVolume v, Vec3 p, boolean sparse) {
        if (p.x < 0 || p.y < 0 || p.z < 0 || p.x >= v.sizeX() || p.y >= v.sizeY() || p.z >= v.sizeZ()) return false;
        return !sparse || v.containsLocal((int)p.x, (int)p.y, (int)p.z);
    }
}
