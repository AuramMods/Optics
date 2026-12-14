package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalMotion;
import art.arcane.portalforge.api.PortalPlacement;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

final class DimensionalRifts {
    private static final ResourceLocation DETACHED = ResourceLocation.tryParse("dimdoors:detached_rift");
    private static final ResourceLocation ENTRANCE = ResourceLocation.tryParse("dimdoors:entrance_rift");
    private static final ResourceLocation PORTAL = ResourceLocation.tryParse("dimdoors:dimensional_portal");
    private static final int RANGE = 32;

    record Anchor(ResourceLocation dimension, BlockPos pos) {
        UUID id() {
            return UUID.nameUUIDFromBytes(("optics:dimdoors/" + dimension + "/" + pos.asLong()).getBytes(StandardCharsets.UTF_8));
        }

        PortalPair.End entrance(Direction facing, boolean door) {
            return end(facing, door ? -0.31 : 0);
        }

        PortalPair.End exit(Direction facing, boolean door) {
            return end(facing, door ? -0.501 : 0);
        }

        private PortalPair.End end(Direction facing, double offset) {
            var opening = new PortalPair.Opening(dimension, pos, facing, 1, 2);
            var placement = PortalPlacement.offset(offset * facing.getStepX(), 0, offset * facing.getStepZ());
            return new PortalPair.End(id(), opening, PortalMotion.hold(placement));
        }
    }

    static boolean isView(PortalViews.Root root) {
        var source = root.source();
        var opening = source.opening();
        return source.id().version() == 3 && source.id().equals(new Anchor(opening.dimension(), opening.origin()).id());
    }

    static void collect(ServerLevel level, Vec3 eye, List<PortalViews.Root> roots) {
        if (roots.size() >= PortalViews.MAX_ROOTS) return;
        var types = BuiltInRegistries.BLOCK_ENTITY_TYPE;
        var detached = types.get(DETACHED);
        var entrance = types.get(ENTRANCE);
        if (detached == null && entrance == null) return;
        var nearby = new ArrayList<BlockEntity>();
        int lastX = SectionPos.blockToSectionCoord(eye.x + RANGE);
        int lastZ = SectionPos.blockToSectionCoord(eye.z + RANGE);
        for (int chunkX = SectionPos.blockToSectionCoord(eye.x - RANGE); chunkX <= lastX; chunkX++) {
            for (int chunkZ = SectionPos.blockToSectionCoord(eye.z - RANGE); chunkZ <= lastZ; chunkZ++) {
                var chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
                if (chunk == null) continue;
                for (var entity : chunk.getBlockEntities().values()) {
                    if ((entity.getType() == detached || entity.getType() == entrance) && !entity.isRemoved()
                        && entity.getBlockPos().closerToCenterThan(eye, RANGE)) nearby.add(entity);
                }
            }
        }
        nearby.sort(Comparator.comparingDouble(entity -> entity.getBlockPos().distToCenterSqr(eye)));
        for (var entity : nearby) {
            if (roots.size() >= PortalViews.MAX_ROOTS) break;
            var state = entity.getBlockState();
            if (!supported(state) || !state.getOptionalValue(BlockStateProperties.OPEN).orElse(true)) continue;
            var source = new Anchor(level.dimension().location(), entity.getBlockPos());
            var target = destination(source, entity.saveWithoutMetadata());
            if (target == null || source.equals(target)) continue;
            var remote = level.getServer().getLevel(ResourceKey.create(Registries.DIMENSION, target.dimension()));
            if (remote == null || !remote.isInWorldBounds(target.pos())) continue;
            var chunk = loadedChunk(remote, target.pos());
            var exit = chunk == null ? null : chunk.getBlockState(target.pos());
            if (exit != null && !supported(exit)) continue;
            var from = source.entrance(facing(level, source.pos(), state), state.getBlock() instanceof DoorBlock);
            var to = exit == null ? target.exit(Direction.NORTH, false)
                : target.exit(facing(remote, target.pos(), exit), exit.getBlock() instanceof DoorBlock);
            roots.add(new PortalViews.Root(from, to, false));
        }
    }

    private static boolean supported(BlockState state) {
        var block = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return DETACHED.equals(block) || PORTAL.equals(block)
            || state.getBlock() instanceof DoorBlock && "dimdoors".equals(block.getNamespace());
    }

    private static LevelChunk loadedChunk(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
    }

    private static Direction facing(ServerLevel level, BlockPos pos, BlockState state) {
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) return state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        return jamb(level, pos.north()) + jamb(level, pos.south()) > jamb(level, pos.east()) + jamb(level, pos.west())
            ? Direction.EAST : Direction.NORTH;
    }

    private static int jamb(ServerLevel level, BlockPos pos) {
        var chunk = loadedChunk(level, pos);
        return chunk != null && chunk.getBlockState(pos).blocksMotion() ? 1 : 0;
    }

    static Anchor destination(Anchor source, CompoundTag tag) {
        if (tag.getBoolean("closing") || tag.getBoolean("locked")) return null;
        var link = tag.getCompound("data").getCompound("destination");
        String type = link.getString("type");
        if (type.equals("dimdoors:public_pocket") || type.equals("dimdoors:template")) {
            link = link.getCompound("wrappedDestination");
            type = link.getString("type");
        }
        var dimension = source.dimension();
        int[] coordinates;
        switch (type) {
            case "dimdoors:global" -> {
                var target = link.getCompound("target");
                dimension = ResourceLocation.tryParse(target.getString("world"));
                if (dimension == null || dimension.getPath().isEmpty()) return null;
                coordinates = target.getIntArray("pos");
            }
            case "dimdoors:local" -> coordinates = link.getIntArray("target");
            case "dimdoors:relative" -> coordinates = link.getIntArray("offset");
            default -> { return null; }
        }
        if (coordinates.length != 3) return null;
        var pos = new BlockPos(coordinates[0], coordinates[1], coordinates[2]);
        return new Anchor(dimension, type.equals("dimdoors:relative") ? source.pos().offset(pos) : pos);
    }

    static PortalPair.End exit(PortalViews.Root root, boolean front) {
        var target = root.target();
        if (front || !isView(root)) return target;
        var opening = target.opening();
        var reversed = new PortalPair.Opening(opening.dimension(), opening.origin(), opening.facing().getOpposite(), 1, 2);
        return new PortalPair.End(target.id(), reversed, target.motion());
    }
}
