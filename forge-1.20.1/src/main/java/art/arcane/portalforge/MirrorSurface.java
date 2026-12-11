package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalBlueprint;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.WeakHashMap;

/** Coplanar boundary triangles share one reflected camera, even across disconnected islands. */
final class MirrorSurface {
    private static final WeakHashMap<PortalBlueprint,List<MirrorSurface>> CACHE = new WeakHashMap<>();
    private static final List<Vec3> NORMALS = normals();
    final int index;
    final Vec3 normal;
    Vec3 point;
    final FloatArrayList vertices = new FloatArrayList();
    Vec3 min, max;

    private MirrorSurface(int index, Vec3 point, Vec3 normal) {
        this.index = index;
        this.point = point;
        this.normal = normal;
    }

    static List<MirrorSurface> of(PortalBlueprint shape) {
        return CACHE.computeIfAbsent(shape, MirrorSurface::build);
    }

    private static List<Vec3> normals() {
        var result = new ArrayList<Vec3>();
        for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++) {
            if (x != 0 || y != 0 || z != 0) result.add(new Vec3(x,y,z).normalize());
        }
        return List.copyOf(result);
    }

    private static List<MirrorSurface> build(PortalBlueprint shape) {
        var groups = new LinkedHashMap<Integer,MirrorSurface>();
        if (shape.shape() == PortalBlueprint.Shape.SMOOTH_VOLUMETRIC) {
            double[] areas = new double[NORMALS.size()];
            shape.smoothSurface().forEachFace((a,b,c,d) -> {
                smoothTriangle(groups,areas,a,b,c);
                smoothTriangle(groups,areas,a,c,d);
            });
            for (var group : groups.values()) group.point = group.point.scale(1 / areas[group.index]);
            return List.copyOf(groups.values());
        }
        BlueprintMesh.emit(shape, (a,b,c,d) -> {
            Vec3 n, point;
            int key;
            if (shape.ellipsoid() != null) {
                var ellipsoid = shape.ellipsoid();
                var normal = ellipsoid.normal(a.add(b).add(c).add(d).scale(0.25));
                key = nearestNormal(normal);
                n = NORMALS.get(key);
                point = ellipsoid.support(n);
            } else {
                var normal = b.subtract(a).cross(d.subtract(a)).normalize();
                int axis = Math.abs(normal.x) > 0.5 ? 0 : Math.abs(normal.y) > 0.5 ? 1 : 2;
                n = switch (axis) { case 0 -> new Vec3(1,0,0); case 1 -> new Vec3(0,1,0); default -> new Vec3(0,0,1); };
                key = axis * 64 + (int)Math.round(n.dot(a));
                point = a;
            }
            var group = groups.computeIfAbsent(key, i -> new MirrorSurface(i,point,n));
            for (var v : new Vec3[]{a,b,c,a,c,d}) group.add(v);
        });
        return List.copyOf(groups.values());
    }

    private static int nearestNormal(Vec3 normal) {
        int closest = 0;
        for (int i=1; i<NORMALS.size(); i++)
            if (normal.dot(NORMALS.get(i)) > normal.dot(NORMALS.get(closest))) closest = i;
        return closest;
    }

    private static void smoothTriangle(LinkedHashMap<Integer,MirrorSurface> groups, double[] areas, Vec3 a, Vec3 b, Vec3 c) {
        var cross = b.subtract(a).cross(c.subtract(a));
        double area = cross.length();
        if (area < 1e-12) return;
        int index = nearestNormal(cross);
        var group = groups.computeIfAbsent(index, i -> new MirrorSurface(i,Vec3.ZERO,NORMALS.get(i)));
        areas[index] += area;
        group.point = group.point.add(a.add(b).add(c).scale(area/3));
        group.add(a); group.add(b); group.add(c);
    }

    private void add(Vec3 v) {
        vertices.add((float)v.x); vertices.add((float)v.y); vertices.add((float)v.z);
        min = min == null ? v : new Vec3(Math.min(min.x,v.x),Math.min(min.y,v.y),Math.min(min.z,v.z));
        max = max == null ? v : new Vec3(Math.max(max.x,v.x),Math.max(max.y,v.y),Math.max(max.z,v.z));
    }
}
