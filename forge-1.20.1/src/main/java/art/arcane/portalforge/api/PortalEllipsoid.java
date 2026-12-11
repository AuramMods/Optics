package art.arcane.portalforge.api;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Tight enclosing ellipsoid in marker-box local coordinates. A planar fit is evaluated in its center plane. */
public final class PortalEllipsoid {
    private final Vec3 center;
    private final Matrix3d basis;
    private final Matrix3d inverse;

    private PortalEllipsoid(Vec3 center, Matrix3d basis) {
        this.center = center;
        this.basis = basis;
        this.inverse = new Matrix3d(basis).invert();
    }

    public Vec3 center() { return center; }

    /** Maps a vector on the unit sphere (unit circle for planar fits) to the fitted surface. */
    public Vec3 surface(Vec3 unit) {
        var v = basis.transform(new Vector3d(unit.x, unit.y, unit.z));
        return center.add(v.x, v.y, v.z);
    }

    /** Exact world-axis half extents of the fitted 3D surface. */
    public Vec3 extents() {
        return new Vec3(basis.getRow(0,new Vector3d()).length(), basis.getRow(1,new Vector3d()).length(),
            basis.getRow(2,new Vector3d()).length());
    }

    Vec3 unitVector(Vec3 vector) {
        var v = inverse.transform(new Vector3d(vector.x, vector.y, vector.z));
        return new Vec3(v.x, v.y, v.z);
    }

    /** Fitted surface point whose outward normal matches the supplied direction. */
    public Vec3 support(Vec3 direction) {
        var unit = basis.transformTranspose(new Vector3d(direction.x,direction.y,direction.z)).normalize();
        return surface(new Vec3(unit.x,unit.y,unit.z));
    }

    public Vec3 normal(Vec3 point) {
        var local = unitVector(point.subtract(center));
        var n = inverse.transformTranspose(new Vector3d(local.x, local.y, local.z)).normalize();
        return new Vec3(n.x, n.y, n.z);
    }

    /** One on the boundary, smaller inside. Project planar points to the center plane first. */
    public double squaredRadius(Vec3 pos) {
        return inverse.transform(new Vector3d(pos.x - center.x, pos.y - center.y, pos.z - center.z)).lengthSquared();
    }

    /** Khachiyan dual updates. All input points have local coordinates, including near the world border. */
    static PortalEllipsoid fit(PortalVolume volume, Direction.Axis flat) {
        var points = extremeCorners(volume, flat);
        int dimensions = flat == null ? 3 : 2;
        var mean = new Vector3d();
        var moment = new Matrix3d().zero();
        for (var p : points) {
            mean.add(p);
            addOuter(moment, p, 1);
        }
        mean.div(points.size());
        moment.scale(1.0 / points.size());
        var cov = new Matrix3d();
        var inv = new Matrix3d();
        var delta = new Vector3d();
        double worst;
        for (int iteration = 0; ; iteration++) {
            cov.set(moment);
            addOuter(cov, mean, -1);
            // A dummy unit axis keeps the planar covariance invertible. All residuals on it are zero.
            if (flat == Direction.Axis.X) cov.m00(1);
            if (flat == Direction.Axis.Y) cov.m11(1);
            if (flat == Direction.Axis.Z) cov.m22(1);
            cov.invert(inv);
            worst = -1;
            Vector3d contact = null;
            for (var p : points) {
                delta.set(p).sub(mean);
                double radius = inv.transform(delta).dot(p.x - mean.x, p.y - mean.y, p.z - mean.z);
                if (radius > worst) {
                    worst = radius;
                    contact = p;
                }
            }
            if (worst <= dimensions * 1.002 || iteration >= 384) break;
            double fraction = (worst - dimensions) / ((dimensions + 1) * worst);
            mean.lerp(contact, fraction);
            moment.scale(1 - fraction);
            addOuter(moment, contact, fraction);
        }
        // Scale by the measured furthest corner, even if the iteration budget ended early.
        cov.scale(worst * (1 + 1e-12));
        // Cholesky factor maps the unit sphere to this quadratic form without unstable eigenvectors.
        double a = Math.sqrt(cov.m00());
        double b = cov.m01() / a, c = cov.m02() / a;
        double d = Math.sqrt(cov.m11() - b * b);
        double e = (cov.m12() - b * c) / d;
        double f = Math.sqrt(cov.m22() - c * c - e * e);
        var basis = new Matrix3d(a, b, c, 0, d, e, 0, 0, f);
        return new PortalEllipsoid(new Vec3(mean.x, mean.y, mean.z), basis);
    }

    private static void addOuter(Matrix3d m, Vector3d v, double weight) {
        double x = v.x * weight, y = v.y * weight, z = v.z * weight;
        m.add(new Matrix3d(x*v.x, x*v.y, x*v.z, y*v.x, y*v.y, y*v.z, z*v.x, z*v.y, z*v.z));
    }

    /** Interior corners on an X line are convex combinations of its ends and impose no extra constraint. */
    private static List<Vector3d> extremeCorners(PortalVolume volume, Direction.Axis flat) {
        int rows = (volume.sizeY() + 1) * (volume.sizeZ() + 1);
        int[] lo = new int[rows], hi = new int[rows];
        Arrays.fill(lo, Integer.MAX_VALUE);
        for (var block : volume.blocks()) {
            var p = block.subtract(volume.origin());
            for (int dy = 0; dy <= 1; dy++) {
                for (int dz = 0; dz <= 1; dz++) {
                    int row = p.getY() + dy + (volume.sizeY() + 1) * (p.getZ() + dz);
                    lo[row] = Math.min(lo[row], p.getX());
                    hi[row] = Math.max(hi[row], p.getX() + 1);
                }
            }
        }
        var points = new ArrayList<Vector3d>();
        for (int i = 0; i < rows; i++) {
            if (lo[i] > hi[i]) continue;
            int y = i % (volume.sizeY() + 1), z = i / (volume.sizeY() + 1);
            if (flat == Direction.Axis.Y && y != 0 || flat == Direction.Axis.Z && z != 0) continue;
            double py = flat == Direction.Axis.Y ? 0.5 : y, pz = flat == Direction.Axis.Z ? 0.5 : z;
            if (flat == Direction.Axis.X) points.add(new Vector3d(0.5, py, pz));
            else {
                points.add(new Vector3d(lo[i], py, pz));
                points.add(new Vector3d(hi[i], py, pz));
            }
        }
        // If all bounding-box corners participate, they alone determine the exact fit.
        var boxCorners = points.stream().filter(p ->
            (flat == Direction.Axis.X || p.x == 0 || p.x == volume.sizeX())
            && (flat == Direction.Axis.Y || p.y == 0 || p.y == volume.sizeY())
            && (flat == Direction.Axis.Z || p.z == 0 || p.z == volume.sizeZ())).toList();
        return boxCorners.size() == (flat == null ? 8 : 4) ? boxCorners : points;
    }
}
