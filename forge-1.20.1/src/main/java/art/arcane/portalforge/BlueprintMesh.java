package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalBlueprint;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** Emits local boundary faces. Flat apertures lie on the middle plane of the marker layer. */
final class BlueprintMesh {
    interface Face {
        void quad(Vec3 a, Vec3 b, Vec3 c, Vec3 d);
    }

    static void emit(PortalBlueprint bp, Face out) {
        var cells = bp.markers();
        var extent = new Vec3(cells.sizeX(), cells.sizeY(), cells.sizeZ());
        switch (bp.shape()) {
            case CUBIC -> {
                if (bp.planar()) {
                    var sign = bp.front().getNormal();
                    var offset = new Vec3(-0.5 * sign.getX(), -0.5 * sign.getY(), -0.5 * sign.getZ());
                    boxFace(out, bp.front(), offset, extent);
                } else for (var side : Direction.values()) boxFace(out, side, Vec3.ZERO, extent);
            }
            case SMOOTH_VOLUMETRIC -> bp.smoothSurface().forEachFace(out::quad);
            case VOLUMETRIC -> {
                var one = new Vec3(1, 1, 1);
                for (var cell : cells.blocks()) {
                    var local = Vec3.atLowerCornerOf(cell.subtract(cells.origin()));
                    for (var side : Direction.values()) {
                        if (!cells.contains(cell.relative(side))) boxFace(out, side, local, one);
                    }
                }
            }
            case PARABOLIC -> {
                int slices = 48;
                for (int i = 0; i < slices; i++) {
                    double a = 2 * Math.PI * i / slices, b = 2 * Math.PI * (i + 1) / slices;
                    if (bp.planar()) {
                        var center = bp.localCenter();
                        out.quad(center, circle(bp, a), circle(bp, b), center);
                    } else {
                        for (int j = 0; j < 24; j++) {
                            double low = Math.PI * (j / 24.0 - 0.5), high = low + Math.PI / 24;
                            out.quad(sphere(bp, b, low), sphere(bp, a, low), sphere(bp, a, high), sphere(bp, b, high));
                        }
                    }
                }
            }
        }
    }

    private static Vec3 circle(PortalBlueprint bp, double angle) {
        double u = Math.cos(angle), v = Math.sin(angle);
        return bp.ellipsoid().surface(switch (bp.front().getAxis()) {
            case X -> new Vec3(0, u, v);
            case Y -> new Vec3(v, 0, u);
            case Z -> new Vec3(u, v, 0);
        });
    }

    private static Vec3 sphere(PortalBlueprint bp, double lon, double lat) {
        return bp.ellipsoid().surface(new Vec3(Math.cos(lon) * Math.cos(lat), Math.sin(lat), Math.sin(lon) * Math.cos(lat)));
    }

    private static void boxFace(Face out, Direction side, Vec3 origin, Vec3 size) {
        Vec3 a, u, v;
        switch (side) {
            case SOUTH -> { a = origin.add(0, 0, size.z); u = new Vec3(size.x, 0, 0); v = new Vec3(0, size.y, 0); }
            case NORTH -> { a = origin; u = new Vec3(0, size.y, 0); v = new Vec3(size.x, 0, 0); }
            case EAST -> { a = origin.add(size.x, 0, 0); u = new Vec3(0, size.y, 0); v = new Vec3(0, 0, size.z); }
            case WEST -> { a = origin; u = new Vec3(0, 0, size.z); v = new Vec3(0, size.y, 0); }
            case UP -> { a = origin.add(0, size.y, 0); u = new Vec3(0, 0, size.z); v = new Vec3(size.x, 0, 0); }
            case DOWN -> { a = origin; u = new Vec3(size.x, 0, 0); v = new Vec3(0, 0, size.z); }
            default -> throw new AssertionError(side);
        }
        out.quad(a, a.add(u), a.add(u).add(v), a.add(v));
    }
}
