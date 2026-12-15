package art.arcane.portalforge.api;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.Objects;

/**
 * A block-aligned wall opening: the anchor of an endpoint. {@code origin} is the lowest world-coordinate cell of
 * the opening, and the opening occupies the cells in front of the wall it faces away from. The portal plane runs
 * through the middle of those cells. A {@link PortalPlacement} can then move and tilt the endpoint away from this
 * anchor without changing it.
 */
public record PortalOpening(ResourceKey<Level> dimension, BlockPos origin, Direction facing, int width, int height,
                            PortalMount mount) {
    public static final int MAX_SIDE = 64;

    public PortalOpening(ResourceKey<Level> dimension, BlockPos origin, Direction facing, int width, int height) {
        this(dimension, origin, facing, width, height, null);
    }

    public PortalOpening {
        Objects.requireNonNull(dimension, "dimension");
        origin = Objects.requireNonNull(origin, "origin").immutable();
        if (facing == null || !facing.getAxis().isHorizontal()
            || width < 1 || height < 1 || width > MAX_SIDE || height > MAX_SIDE) {
            throw new IllegalArgumentException("Use a wall-facing opening between 1 × 1 and 64 × 64 blocks.");
        }
    }

    /** The opening spanned by two corner cells on the same wall plane. */
    public static PortalOpening between(ResourceKey<Level> dimension, Direction facing, BlockPos a, BlockPos b) {
        if (facing == null || !facing.getAxis().isHorizontal()) {
            throw new IllegalArgumentException("Use a north, south, east or west facing.");
        }
        Direction.Axis axis = facing.getAxis();
        if (a.get(axis) != b.get(axis)) {
            throw new IllegalArgumentException("Choose two corners on the same wall plane.");
        }
        long columns = axis == Direction.Axis.X ? Math.abs((long) a.getZ() - b.getZ()) : Math.abs((long) a.getX() - b.getX());
        long rows = Math.abs((long) a.getY() - b.getY());
        if (columns >= MAX_SIDE || rows >= MAX_SIDE) {
            throw new IllegalArgumentException("Each opening can be at most 64 blocks wide and high.");
        }
        var minimum = new BlockPos(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()));
        return new PortalOpening(dimension, minimum, facing, (int) columns + 1, (int) rows + 1);
    }

    /** The cell diagonally opposite {@link #origin()}. */
    public BlockPos farCorner() {
        return facing.getAxis() == Direction.Axis.X ? origin.offset(0, height - 1, width - 1)
            : origin.offset(width - 1, height - 1, 0);
    }

    public PortalOpening movedTo(BlockPos origin) {
        return new PortalOpening(dimension, origin, facing, width, height, mount);
    }

    public PortalOpening facing(Direction facing) {
        return new PortalOpening(dimension, origin, facing, width, height, mount);
    }
}
