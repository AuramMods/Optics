package art.arcane.portalforge.api;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Objects;

/** The exact markers and fitted local geometry shown by the wand before it consumes any blocks. */
public final class PortalBlueprint {
    public enum Shape { CUBIC, PARABOLIC, VOLUMETRIC, SMOOTH_VOLUMETRIC;
        public boolean usesMarkerVolume() { return this == VOLUMETRIC || this == SMOOTH_VOLUMETRIC; }
    }

    private final PortalVolume markers;
    private final Shape shape;
    private final Direction front;
    private final boolean planar;
    private final PortalEllipsoid ellipsoid;

    public PortalBlueprint(PortalVolume markers, Shape shape, Direction clickedFace) {
        this.markers = Objects.requireNonNull(markers);
        this.shape = Objects.requireNonNull(shape);
        Objects.requireNonNull(clickedFace);
        if (markers.isEmpty()) throw new IllegalArgumentException("A blueprint needs at least one portal marker.");
        planar = !shape.usesMarkerVolume() && (markers.sizeX() == 1 || markers.sizeY() == 1 || markers.sizeZ() == 1);
        if (!planar || clickedFace.getAxis().choose(markers.sizeX(), markers.sizeY(), markers.sizeZ()) == 1)
            front = clickedFace;
        else if (markers.sizeZ() == 1) front = Direction.SOUTH;
        else if (markers.sizeX() == 1) front = Direction.EAST;
        else front = Direction.UP;
        ellipsoid = shape == Shape.PARABOLIC ? PortalEllipsoid.fit(markers, planar ? front.getAxis() : null) : null;
    }

    private PortalBlueprint(PortalBlueprint original) {
        markers = original.markers;
        shape = original.shape;
        front = original.front.getOpposite();
        planar = original.planar;
        ellipsoid = original.ellipsoid;
        surface = original.surface;
    }

    public synchronized PortalBlueprint flipped() { return new PortalBlueprint(this); }

    public PortalVolume markers() { return markers; }
    public Shape shape() { return shape; }
    public Direction front() { return front; }
    public boolean planar() { return planar; }
    public PortalEllipsoid ellipsoid() { return ellipsoid; }
    private SmoothVolumeSurface surface;
    /** The immutable local boundary of a Smooth Volumetric blueprint. */
    public synchronized SmoothVolumeSurface smoothSurface() {
        if (shape != Shape.SMOOTH_VOLUMETRIC) throw new IllegalStateException("Requires a smooth volumetric blueprint.");
        if (surface == null) surface = new SmoothVolumeSurface(markers);
        return surface;
    }
    public Vec3 localCenter() {
        return ellipsoid == null ? new Vec3(markers.sizeX() * 0.5, markers.sizeY() * 0.5, markers.sizeZ() * 0.5)
            : ellipsoid.center();
    }

    @Override public boolean equals(Object other) {
        return other instanceof PortalBlueprint b && shape == b.shape && front == b.front && markers.equals(b.markers);
    }
    @Override public int hashCode() { return Objects.hash(markers,shape,front); }

    /** A six-connected marker component. Supports connect islands only in volumetric mode and never enter the shape. */
    public static PortalBlueprint select(ServerLevel level, BlockPos start, Direction clickedFace, Shape shape,
                                         Block marker, Block support) {
        if (!level.hasChunkAt(start) || !level.getBlockState(start).is(marker))
            throw new IllegalArgumentException("Aim at a placed Portal Block.");
        var queue = new ArrayDeque<BlockPos>();
        var checked = new HashSet<BlockPos>();
        var cells = new ArrayList<BlockPos>();
        queue.add(start.immutable());
        checked.add(start.immutable());
        int minX = start.getX(), minY = start.getY(), minZ = start.getZ();
        int maxX = minX, maxY = minY, maxZ = minZ;
        while (!queue.isEmpty()) {
            var pos = queue.removeFirst();
            if (level.getBlockState(pos).is(marker)) cells.add(pos);
            minX = Math.min(minX, pos.getX()); minY = Math.min(minY, pos.getY()); minZ = Math.min(minZ, pos.getZ());
            maxX = Math.max(maxX, pos.getX()); maxY = Math.max(maxY, pos.getY()); maxZ = Math.max(maxZ, pos.getZ());
            if (Math.max(maxX-minX, Math.max(maxY-minY, maxZ-minZ)) >= PortalVolume.MAX_SIDE)
                throw new IllegalArgumentException("The connected structure exceeds 32 blocks on one axis. Split it or remove a bridge.");
            for (Direction side : Direction.values()) {
                var next = pos.relative(side);
                if (level.isOutsideBuildHeight(next) || !checked.add(next)) continue;
                if (!level.hasChunkAt(next))
                    throw new IllegalArgumentException("Part of the selection borders an unloaded chunk. Load the area and try again.");
                var state = level.getBlockState(next);
                if (state.is(marker) || shape.usesMarkerVolume() && state.is(support)) queue.addLast(next);
            }
        }
        return new PortalBlueprint(PortalVolume.of(level.dimension(), cells), shape, clickedFace);
    }
}
