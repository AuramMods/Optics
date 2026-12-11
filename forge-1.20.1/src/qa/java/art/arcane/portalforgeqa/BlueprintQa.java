package art.arcane.portalforgeqa;

import art.arcane.portalforge.api.BlueprintIntersection;
import art.arcane.portalforge.api.PortalBlueprint;
import art.arcane.portalforge.api.PortalBlueprint.Shape;
import art.arcane.portalforge.api.PortalVolume;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;

final class BlueprintQa {
    static void run(ServerLevel level) {
        var marker = ForgeRegistries.BLOCKS.getValue(ResourceLocation.tryParse("optics_portals:portal_block"));
        var support = ForgeRegistries.BLOCKS.getValue(ResourceLocation.tryParse("optics_portals:portal_support"));
        var p = new BlockPos(15, 200, 16);
        level.getChunkAt(p);
        for (int x = -1; x <= 1; x++)
            for (int z = -1; z <= 1; z++) level.getChunk((p.getX() >> 4) + x, (p.getZ() >> 4) + z);
        for (var pos : new BlockPos[]{p, p.above(), p.east(), p.east(3), p.east(4).above()})
            level.setBlockAndUpdate(pos, marker.defaultBlockState());
        level.setBlockAndUpdate(p.east(2), support.defaultBlockState());
        var l = PortalBlueprint.select(level, p, Direction.UP, Shape.CUBIC, marker, support);
        check(l.planar() && l.front().getAxis() == Direction.Axis.Z && l.markers().cellCount() == 3
            && l.markers().sizeX() == 2 && l.markers().sizeY() == 2, "L across chunk seam");
        var v = PortalBlueprint.select(level, p, Direction.SOUTH, Shape.VOLUMETRIC, marker, support);
        check(!v.planar() && v.markers().cellCount() == 4 && !v.markers().contains(p.east(2))
            && !v.markers().contains(p.east(4).above()), "support bridges islands but contributes no surface");
        var smooth = PortalBlueprint.select(level,p,Direction.SOUTH,Shape.SMOOTH_VOLUMETRIC,marker,support);
        check(!smooth.planar() && smooth.markers().equals(v.markers()), "smooth selection preserves support-only gap");
        check(BlueprintIntersection.first(smooth,new Vec3(2.5,0.5,-1),new Vec3(2.5,0.5,2)) == null, "smooth support is not a portal");
        var start = new Vec3(3.02,0.02,-1);
        var end = start.add(0,0,3);
        check(BlueprintIntersection.first(v,start,end) != null && BlueprintIntersection.first(smooth,start,end) == null,
            "rounded silhouette opens the exact voxel corner");
        var center = new Vec3(3.5,0.5,0.5);
        var cornerRay = center.add(1,1,1);
        var into = BlueprintIntersection.first(smooth,cornerRay,center);
        var out = BlueprintIntersection.first(smooth,center,cornerRay);
        check(into != null && out != null && Math.abs(into.fraction()+out.fraction()-1) < 1e-8 &&
            into.normal().dot(new Vec3(1,1,1).normalize()) > 0.9, "smooth mesh gives the same angled entry and exit");
        var cube = new PortalBlueprint(PortalVolume.box(level.dimension(), p, p.offset(3, 3, 3)), Shape.PARABOLIC, Direction.UP);
        check(!cube.planar() && cube.localCenter().distanceTo(new Vec3(2, 2, 2)) < 1e-9, "cube center");
        check(Math.abs(cube.ellipsoid().surface(new Vec3(1, 0, 0)).x - 2 - Math.sqrt(12)) < 1e-8, "circumsphere");
        for (var direction : Direction.values()) {
            var dot = new PortalBlueprint(PortalVolume.box(level.dimension(), p, p), Shape.PARABOLIC, direction);
            check(dot.planar() && dot.front() == direction, "single marker front");
            check(Math.abs(dot.ellipsoid().squaredRadius(dot.localCenter()) ) < 1e-15, "single marker finite");
        }
        for (boolean spatial : new boolean[]{false, true}) {
            var diagonal = new ArrayList<BlockPos>();
            for (int i = 0; i < 14; i++) {
                diagonal.add(p.offset(i, i, spatial ? i / 3 : 0));
                diagonal.add(p.offset(i, i + 1, spatial ? i / 3 : 0));
                if (spatial && i % 3 == 2) diagonal.add(p.offset(i, i + 1, i / 3 + 1));
            }
            var fit = new PortalBlueprint(PortalVolume.of(level.dimension(), diagonal), Shape.PARABOLIC, Direction.NORTH);
            var ellipse = fit.ellipsoid();
            check(fit.planar() != spatial, "planar/spatial distinction");
            for (var markerPos : diagonal) {
                var local = markerPos.subtract(fit.markers().origin());
                for (int mask = 0; mask < 8; mask++) {
                    var corner = new Vec3(local.getX() + (mask & 1), local.getY() + ((mask >> 1) & 1),
                        spatial ? local.getZ() + ((mask >> 2) & 1) : 0.5);
                    check(ellipse.squaredRadius(corner) <= 1.00000001, "all tilted fit corners enclosed");
                }
            }
            check(ellipse.squaredRadius(new Vec3(0, 14, spatial ? 2 : 0.5)) > 2, "fit rejects off-diagonal box corners");
        }
        var large = new PortalBlueprint(PortalVolume.box(level.dimension(), p, p.offset(31,31,31)), Shape.PARABOLIC, Direction.SOUTH);
        var edge = large.ellipsoid().squaredRadius(new Vec3(32,32,32));
        check(large.markers().cellCount()==32768 && Math.abs(edge-1)<1e-6, "maximum cube enclosing sphere");
        var line = p.above(8);
        for (int i=0;i<=32;i++) {
            var next = line.east(i);
            level.getChunkAt(next.east());
            level.getChunkAt(next.north());
            level.setBlockAndUpdate(next,marker.defaultBlockState());
        }
        boolean oversized = false;
        try { PortalBlueprint.select(level,line,Direction.SOUTH,Shape.CUBIC,marker,support); }
        catch (IllegalArgumentException rejected) { oversized = rejected.getMessage().contains("exceeds 32"); }
        check(oversized && level.getBlockState(line.east(32)).is(marker), "oversized selection fails intact");
        System.out.println("OPTICS_BLUEPRINT_QA passed");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
