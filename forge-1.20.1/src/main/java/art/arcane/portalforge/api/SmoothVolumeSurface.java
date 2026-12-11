package art.arcane.portalforge.api;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** Surface nets on a smoothly interpolated field of marker centers. All consumers share the same triangle split. */
public final class SmoothVolumeSurface {
    @FunctionalInterface
    public interface FaceConsumer { void quad(Vec3 a, Vec3 b, Vec3 c, Vec3 d); }

    private record Face(Vec3 a, Vec3 b, Vec3 c, Vec3 d) {}
    private record Patch(AABB bounds, List<Face> faces) {}
    private final List<Patch> patches;
    private static final int SAMPLES = 3;
    private static final int PATCH_BLOCKS = 4;

    SmoothVolumeSurface(PortalVolume volume) {
        // Offset the grid by half a sample so flat walls lie between rows of samples.
        int nx = volume.sizeX() * SAMPLES + 2, ny = volume.sizeY() * SAMPLES + 2, nz = volume.sizeZ() * SAMPLES + 2;
        int[] stride = {1, nx, nx * ny};
        float[] density = new float[nx * ny * nz];
        Vec3[] vertices = new Vec3[density.length];
        for (int z = 0; z < nz; z++) for (int y = 0; y < ny; y++) for (int x = 0; x < nx; x++) {
            density[x + nx * (y + ny * z)] = density(volume, coord(x), coord(y), coord(z));
        }
        var groups = new LinkedHashMap<Long,List<Face>>();
        for (int z = 0; z < nz - 1; z++) for (int y = 0; y < ny - 1; y++) for (int x = 0; x < nx - 1; x++) {
            int i = x + nx * (y + ny * z);
            int mask = 0;
            for (int k = 0; k < 8; k++) {
                if (density[i + offset(k, nx, nx * ny)] > 0.5f) mask |= 1 << k;
            }
            if (mask == 0 || mask == 255) continue;
            // The dual vertex is the centroid of all edge crossings of this grid cube.
            double sx = 0, sy = 0, sz = 0;
            int count = 0;
            for (int axis = 0; axis < 3; axis++) for (int k = 0; k < 8; k++) {
                int bit = 1 << axis;
                if ((k & bit) != 0 || !crosses(mask, k, k | bit)) continue;
                int first = i + offset(k, nx, nx * ny);
                double t = (0.5 - density[first]) / (density[first + stride[axis]] - density[first]);
                sx += (k & 1) + (axis == 0 ? t : 0);
                sy += (k >> 1 & 1) + (axis == 1 ? t : 0);
                sz += (k >> 2) + (axis == 2 ? t : 0);
                count++;
            }
            vertices[i] = new Vec3(coord(x + sx/count), coord(y + sy/count), coord(z + sz/count));
            // The four cells incident to a crossing edge share their dual vertices.
            for (int axis = 0; axis < 3; axis++) {
                if (!crosses(mask, 0, 1 << axis)) continue;
                int u = stride[(axis + 1) % 3], v = stride[(axis + 2) % 3];
                var a = vertices[i];
                var b = vertices[i-u];
                var c = vertices[i-u-v];
                var d = vertices[i-v];
                int tile = PATCH_BLOCKS * SAMPLES;
                long key = BlockPos.asLong(x/tile, y/tile, z/tile);
                groups.computeIfAbsent(key, unused -> new ArrayList<>()).add(
                    (mask & 1) != 0 ? new Face(a,b,c,d) : new Face(a,d,c,b));
            }
        }
        patches = groups.entrySet().stream().map(entry -> {
            var tile = BlockPos.of(entry.getKey());
            var min = Vec3.atLowerCornerOf(tile).scale(PATCH_BLOCKS);
            // Incident grid cubes extend one sample beyond a tile, plus the half-sample grid offset.
            return new Patch(new AABB(min,min.add(PATCH_BLOCKS,PATCH_BLOCKS,PATCH_BLOCKS)).inflate(1), entry.getValue());
        }).toList();
    }

    private static boolean crosses(int mask, int a, int b) {
        return ((mask >>> a) & 1) != ((mask >>> b) & 1);
    }

    private static double coord(double grid) { return (grid - 0.5) / SAMPLES; }
    private static int offset(int corner, int nyStride, int nzStride) {
        return (corner & 1) + (corner >> 1 & 1) * nyStride + (corner >> 2) * nzStride;
    }
    private static double smooth(double t) { return t * t * (3 - 2 * t); }

    private static float density(PortalVolume volume, double x, double y, double z) {
        int ix = (int)Math.floor(x-0.5), iy = (int)Math.floor(y-0.5), iz = (int)Math.floor(z-0.5);
        double u = smooth(x-0.5-ix), v = smooth(y-0.5-iy), w = smooth(z-0.5-iz);
        double sum = 0;
        for (int k = 0; k < 8; k++) {
            int dx = k & 1, dy = k >> 1 & 1, dz = k >> 2;
            if (volume.containsLocal(ix+dx, iy+dy, iz+dz))
                sum += (dx == 0 ? 1-u : u) * (dy == 0 ? 1-v : v) * (dz == 0 ? 1-w : w);
        }
        return (float)sum;
    }

    public void forEachFace(FaceConsumer consumer) {
        for (var patch : patches) for (var f : patch.faces) consumer.quad(f.a, f.b, f.c, f.d);
    }

    BlueprintIntersection first(Vec3 start, Vec3 end) {
        var delta = end.subtract(start);
        BlueprintIntersection best = null;
        for (var patch : patches) {
            if (!patch.bounds.contains(start) && patch.bounds.clip(start,end).isEmpty()) continue;
            for (var f : patch.faces) {
                best = intersect(start,delta,f.a,f.b,f.c,best);
                best = intersect(start,delta,f.a,f.c,f.d,best);
            }
        }
        return best;
    }

    private static BlueprintIntersection intersect(Vec3 start, Vec3 delta, Vec3 a, Vec3 b, Vec3 c, BlueprintIntersection best) {
        var u = b.subtract(a);
        var v = c.subtract(a);
        var p = delta.cross(v);
        double det = u.dot(p);
        if (Math.abs(det) < 1e-12) return best;
        var from = start.subtract(a);
        double s = from.dot(p) / det;
        if (s < -1e-9 || s > 1+1e-9) return best;
        var q = from.cross(u);
        double t = delta.dot(q) / det;
        if (t < -1e-9 || s+t > 1+1e-9) return best;
        double hit = v.dot(q) / det;
        return hit >= 0 && hit <= 1 && (best == null || hit < best.fraction())
            ? new BlueprintIntersection(hit,u.cross(v).normalize()) : best;
    }
}
