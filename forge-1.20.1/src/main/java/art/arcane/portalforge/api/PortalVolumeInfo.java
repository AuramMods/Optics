package art.arcane.portalforge.api;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * A volume portal as saved. The volume's box maps onto a box of the same size in the target dimension whose minimum
 * corner is {@code targetOrigin}, turned by {@code rotation} about the vertical axis. A live volume re-reads its cells
 * from the world (every block that is not air) once a second.
 */
public record PortalVolumeInfo(UUID id, PortalVolume volume, ResourceKey<Level> targetDimension, BlockPos targetOrigin,
                               Rotation rotation, boolean live) {
    public PortalVolumeInfo {
        targetOrigin = targetOrigin.immutable();
    }

    /** The destination box. */
    public AABB targetBounds() {
        boolean turned = rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90;
        int sx = turned ? volume.sizeZ() : volume.sizeX();
        int sz = turned ? volume.sizeX() : volume.sizeZ();
        return new AABB(targetOrigin.getX(), targetOrigin.getY(), targetOrigin.getZ(),
            targetOrigin.getX() + sx, targetOrigin.getY() + volume.sizeY(), targetOrigin.getZ() + sz);
    }

    /** Maps a point near the volume to the matching point at the destination. */
    public Vec3 toTarget(Vec3 point) {
        var source = volume.bounds().getCenter();
        return targetBounds().getCenter().add(rotate(point.subtract(source), rotation));
    }

    /** Turns a direction the way {@link #toTarget} turns points. */
    public Vec3 toTargetDirection(Vec3 direction) {
        return rotate(direction, rotation);
    }

    /** Matches {@link BlockPos#rotate}: clockwise as seen from above. */
    static Vec3 rotate(Vec3 v, Rotation rotation) {
        return switch (rotation) {
            case NONE -> v;
            case CLOCKWISE_90 -> new Vec3(-v.z, v.y, v.x);
            case CLOCKWISE_180 -> new Vec3(-v.x, v.y, -v.z);
            case COUNTERCLOCKWISE_90 -> new Vec3(v.z, v.y, -v.x);
        };
    }
}
