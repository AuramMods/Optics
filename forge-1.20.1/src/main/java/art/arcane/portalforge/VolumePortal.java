package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalMotion;
import art.arcane.portalforge.api.PortalVolume;
import art.arcane.portalforge.api.PortalVolumeInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Rotation;
import org.joml.Matrix3d;
import org.joml.Vector3d;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * A saved volume portal. Its views use two synthetic endpoints centred on the source and destination boxes, so the
 * destination's sections, environment and lighting stream exactly as they do for a flat portal's exit.
 */
record VolumePortal(UUID id, PortalVolume volume, ResourceLocation targetDimension, BlockPos targetOrigin,
                    Rotation rotation, boolean live) {
    private static final int MAX_WORDS = (PortalVolume.MAX_SIDE * PortalVolume.MAX_SIDE * PortalVolume.MAX_SIDE) / 64;

    VolumePortal {
        java.util.Objects.requireNonNull(rotation, "rotation");
        targetOrigin = targetOrigin.immutable();
    }

    static VolumePortal of(PortalVolumeInfo info) {
        return new VolumePortal(info.id(), info.volume(), info.targetDimension().location(), info.targetOrigin(),
            info.rotation(), info.live());
    }

    PortalVolumeInfo info() {
        return new PortalVolumeInfo(id, volume, ResourceKey.create(Registries.DIMENSION, targetDimension), targetOrigin,
            rotation, live);
    }

    VolumePortal withVolume(PortalVolume next) {
        return new VolumePortal(id, next, targetDimension, targetOrigin, rotation, live);
    }

    VolumePortal withTarget(ResourceLocation dimension, BlockPos origin, Rotation turn) {
        return new VolumePortal(id, volume, dimension, origin, turn, live);
    }

    VolumePortal withLive(boolean next) {
        return new VolumePortal(id, volume, targetDimension, targetOrigin, rotation, next);
    }

    ResourceLocation dimension() {
        return volume.dimension().location();
    }

    UUID targetId() {
        return UUID.nameUUIDFromBytes(("optics-volume-target:" + id).getBytes(StandardCharsets.UTF_8));
    }

    boolean turned() {
        return rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90;
    }

    int targetSizeX() {
        return turned() ? volume.sizeZ() : volume.sizeX();
    }

    int targetSizeZ() {
        return turned() ? volume.sizeX() : volume.sizeZ();
    }

    BlockPos targetFarCorner() {
        return targetOrigin.offset(targetSizeX() - 1, volume.sizeY() - 1, targetSizeZ() - 1);
    }

    Vector3d sourceCenter() {
        var origin = volume.origin();
        return new Vector3d(origin.getX() + volume.sizeX() / 2.0, origin.getY() + volume.sizeY() / 2.0,
            origin.getZ() + volume.sizeZ() / 2.0);
    }

    Vector3d targetCenter() {
        return new Vector3d(targetOrigin.getX() + targetSizeX() / 2.0, targetOrigin.getY() + volume.sizeY() / 2.0,
            targetOrigin.getZ() + targetSizeZ() / 2.0);
    }

    /** Turns source directions into destination directions, matching {@link BlockPos#rotate}. */
    Matrix3d rotationMatrix() {
        // JOML's constructor takes columns: the images of +X, +Y and +Z.
        return switch (rotation) {
            case NONE -> new Matrix3d();
            case CLOCKWISE_90 -> new Matrix3d(0, 0, 1, 0, 1, 0, -1, 0, 0);
            case CLOCKWISE_180 -> new Matrix3d(-1, 0, 0, 0, 1, 0, 0, 0, -1);
            case COUNTERCLOCKWISE_90 -> new Matrix3d(0, 0, -1, 0, 1, 0, 1, 0, 0);
        };
    }

    /** Maps a source point to the matching destination point. */
    Vector3d toTarget(double x, double y, double z) {
        var source = sourceCenter();
        return rotationMatrix().transform(new Vector3d(x - source.x, y - source.y, z - source.z)).add(targetCenter());
    }

    PortalPair.End source() {
        return new PortalPair.End(id, opening(dimension(), center(volume.origin(), volume.sizeX(), volume.sizeY(),
            volume.sizeZ()), volume.sizeX(), volume.sizeY(), volume.sizeZ()), PortalMotion.REST);
    }

    PortalPair.End target() {
        return new PortalPair.End(targetId(), opening(targetDimension, center(targetOrigin, targetSizeX(), volume.sizeY(),
            targetSizeZ()), targetSizeX(), volume.sizeY(), targetSizeZ()), PortalMotion.REST);
    }

    PortalViews.Root root() {
        return new PortalViews.Root(source(), target(), false, this);
    }

    private static BlockPos center(BlockPos origin, int sx, int sy, int sz) {
        return origin.offset(sx / 2, sy / 2, sz / 2);
    }

    private static PortalPair.Opening opening(ResourceLocation dimension, BlockPos center, int sx, int sy, int sz) {
        return new PortalPair.Opening(dimension, center, Direction.SOUTH, Math.max(sx, sz), sy);
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("dimension", dimension().toString());
        tag.putLong("origin", volume.origin().asLong());
        tag.putByte("sizeX", (byte) volume.sizeX());
        tag.putByte("sizeY", (byte) volume.sizeY());
        tag.putByte("sizeZ", (byte) volume.sizeZ());
        tag.putLongArray("cells", volume.toLongArray());
        tag.putString("targetDimension", targetDimension.toString());
        tag.putLong("targetOrigin", targetOrigin.asLong());
        tag.putString("rotation", rotation.name());
        tag.putBoolean("live", live);
        return tag;
    }

    static VolumePortal load(CompoundTag tag) {
        var dimension = ResourceKey.create(Registries.DIMENSION, ResourceLocation.tryParse(tag.getString("dimension")));
        var volume = PortalVolume.fromLongArray(dimension, BlockPos.of(tag.getLong("origin")), tag.getByte("sizeX"),
            tag.getByte("sizeY"), tag.getByte("sizeZ"), tag.getLongArray("cells"));
        return new VolumePortal(tag.getUUID("id"), volume, ResourceLocation.tryParse(tag.getString("targetDimension")),
            BlockPos.of(tag.getLong("targetOrigin")), Rotation.valueOf(tag.getString("rotation")), tag.getBoolean("live"));
    }

    void write(FriendlyByteBuf buffer) {
        buffer.writeUUID(id);
        buffer.writeResourceLocation(dimension());
        buffer.writeBlockPos(volume.origin());
        buffer.writeByte(volume.sizeX()).writeByte(volume.sizeY()).writeByte(volume.sizeZ());
        buffer.writeLongArray(volume.toLongArray());
        buffer.writeResourceLocation(targetDimension);
        buffer.writeBlockPos(targetOrigin);
        buffer.writeEnum(rotation);
        buffer.writeBoolean(live);
    }

    static VolumePortal read(FriendlyByteBuf buffer) {
        var id = buffer.readUUID();
        var dimension = ResourceKey.create(Registries.DIMENSION, buffer.readResourceLocation());
        var origin = buffer.readBlockPos();
        int sx = buffer.readUnsignedByte(), sy = buffer.readUnsignedByte(), sz = buffer.readUnsignedByte();
        var volume = PortalVolume.fromLongArray(dimension, origin, sx, sy, sz, buffer.readLongArray(null, MAX_WORDS));
        return new VolumePortal(id, volume, buffer.readResourceLocation(), buffer.readBlockPos(),
            buffer.readEnum(Rotation.class), buffer.readBoolean());
    }
}
