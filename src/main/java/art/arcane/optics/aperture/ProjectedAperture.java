package art.arcane.optics.aperture;

import art.arcane.optics.aperture.AperturePolygon.ClipVertex;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Convex silhouette in the original, unjittered viewport. Coordinates span zero to one. */
public final class ProjectedAperture {
    private record Point(double x, double y) {
        static Point project(ClipVertex p) {
            return new Point(0.5 + 0.5 * p.x() / p.w(), 0.5 + 0.5 * p.y() / p.w());
        }
        Point toward(Point other, double t) {
            return new Point(x + t * (other.x - x), y + t * (other.y - y));
        }
    }

    public static final ProjectedAperture VIEWPORT = new ProjectedAperture(List.of(
        new Point(0, 0), new Point(1, 0), new Point(1, 1), new Point(0, 1)));
    private static final ProjectedAperture EMPTY = new ProjectedAperture(List.of());
    private final List<Point> vertices;
    private final double area;

    private ProjectedAperture(List<Point> vertices) {
        this.vertices = vertices;
        double twiceArea = 0;
        for (int i = 2; i < vertices.size(); i++)
            twiceArea += cross(vertices.getFirst(), vertices.get(i - 1), vertices.get(i));
        area = Math.clamp(twiceArea * 0.5, 0, 1);
    }

    public double coverage() { return area; }

    /**
     * Project a quad (four corners) or a box (eight). Index bits select positive local X, Y, and Z.
     * Intersect edges with the OpenGL near plane before the perspective divide. Each ancestor is
     * already clipped to the player's viewport. Storage and work are independent of screen size.
     */
    public ProjectedAperture opening(ClipVertex[] corners) {
        if (corners.length != 4 && corners.length != 8) throw new IllegalArgumentException("Expected a quad or box");
        if (area == 0) return EMPTY;
        var points = new ArrayList<Point>(corners.length + 4);
        for (int i = 0; i < corners.length; i++) {
            var a = corners[i];
            double da = a.z() + a.w();
            if (da >= 0 && a.w() > 0) points.add(Point.project(a));
            for (int bit = 1; bit < corners.length; bit <<= 1) {
                if ((i & bit) != 0) continue;
                var b = corners[i | bit];
                double db = b.z() + b.w();
                if ((da < 0) == (db < 0)) continue;
                double t = da / (da - db);
                double w = a.w() + t * (b.w() - a.w());
                if (w > 0) points.add(new Point(0.5 + 0.5 * (a.x() + t * (b.x() - a.x())) / w,
                    0.5 + 0.5 * (a.y() + t * (b.y() - a.y())) / w));
            }
        }
        if (points.size() < 3) return EMPTY;
        var outline = hull(points);
        var a = vertices.getLast();
        for (var b : vertices) {
            outline = clip(outline, a, b);
            if (outline.size() < 3) return EMPTY;
            a = b;
        }
        return new ProjectedAperture(outline);
    }

    private static double cross(Point a, Point b, Point c) {
        return (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
    }

    private static List<Point> hull(ArrayList<Point> points) {
        points.sort(Comparator.comparingDouble(Point::x).thenComparingDouble(Point::y));
        var hull = new ArrayList<Point>(points.size() + 1);
        for (Point p : points) append(hull, p, 0);
        int upper = hull.size() - 1;
        for (int i = points.size() - 2; i >= 0; i--) append(hull, points.get(i), upper);
        hull.removeLast();
        return hull;
    }

    private static void append(ArrayList<Point> hull, Point p, int start) {
        while (hull.size() >= start + 2 && cross(hull.get(hull.size() - 2), hull.getLast(), p) <= 0) hull.removeLast();
        hull.add(p);
    }

    private static List<Point> clip(List<Point> polygon, Point a, Point b) {
        boolean inside = true;
        for (var p : polygon) {
            if (cross(a, b, p) < 0) { inside = false; break; }
        }
        if (inside) return polygon;
        var result = new ArrayList<Point>(polygon.size() + 1);
        var previous = polygon.getLast();
        double d0 = cross(a, b, previous);
        for (var current : polygon) {
            double d1 = cross(a, b, current);
            if ((d0 < 0) != (d1 < 0)) result.add(previous.toward(current, d0 / (d0 - d1)));
            if (d1 >= 0) result.add(current);
            previous = current;
            d0 = d1;
        }
        return result;
    }
}
