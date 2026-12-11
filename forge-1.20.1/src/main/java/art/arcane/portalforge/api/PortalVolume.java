package art.arcane.portalforge.api;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * A set of whole blocks inside a box of up to {@link #MAX_SIDE} blocks per side. As a volume portal, the surface of
 * the set is the window: players see the destination wherever that surface covers the screen, from any angle. See
 * {@link PortalService#volume}. Instances are immutable.
 */
public final class PortalVolume {
    public static final int MAX_SIDE = 32;
    /** The most exposed block faces a volume may have. A solid 32-block cube has 6144. */
    public static final int MAX_FACES = 16_384;

    private final ResourceKey<Level> dimension;
    private final BlockPos origin;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final BitSet cells;
    private final int faces;

    private PortalVolume(ResourceKey<Level> dimension, BlockPos origin, int sizeX, int sizeY, int sizeZ, BitSet cells) {
        this.dimension = Objects.requireNonNull(dimension, "dimension");
        this.origin = Objects.requireNonNull(origin, "origin").immutable();
        if (sizeX < 1 || sizeY < 1 || sizeZ < 1 || sizeX > MAX_SIDE || sizeY > MAX_SIDE || sizeZ > MAX_SIDE) {
            throw new IllegalArgumentException("A volume box must be 1 to " + MAX_SIDE + " blocks on each side.");
        }
        if (cells.length() > sizeX * sizeY * sizeZ) throw new IllegalArgumentException("A cell is outside the volume box.");
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
        this.cells = cells;
        this.faces = countFaces();
        if (faces > MAX_FACES) {
            throw new IllegalArgumentException("The volume has " + faces + " exposed faces; the limit is " + MAX_FACES + ".");
        }
    }

    /** Every block in the box between two corners, inclusive. */
    public static PortalVolume box(ResourceKey<Level> dimension, BlockPos from, BlockPos to) {
        var min = min(from, to);
        int sx = extent(from.getX(), to.getX());
        int sy = extent(from.getY(), to.getY());
        int sz = extent(from.getZ(), to.getZ());
        var cells = new BitSet(sx * sy * sz);
        cells.set(0, sx * sy * sz);
        return new PortalVolume(dimension, min, sx, sy, sz, cells);
    }

    /** Exactly these blocks. The box is their bounding box. */
    public static PortalVolume of(ResourceKey<Level> dimension, Collection<BlockPos> blocks) {
        if (blocks.isEmpty()) throw new IllegalArgumentException("A volume needs at least one block.");
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (var block : blocks) {
            minX = Math.min(minX, block.getX());
            minY = Math.min(minY, block.getY());
            minZ = Math.min(minZ, block.getZ());
            maxX = Math.max(maxX, block.getX());
            maxY = Math.max(maxY, block.getY());
            maxZ = Math.max(maxZ, block.getZ());
        }
        int sx = extent(minX, maxX), sy = extent(minY, maxY), sz = extent(minZ, maxZ);
        var cells = new BitSet(sx * sy * sz);
        for (var block : blocks) {
            cells.set(index(block.getX() - minX, block.getY() - minY, block.getZ() - minZ, sx, sy));
        }
        return new PortalVolume(dimension, new BlockPos(minX, minY, minZ), sx, sy, sz, cells);
    }

    /** The blocks in the box that are not air. The box keeps its full size even if its edges are empty. */
    public static PortalVolume capture(Level level, BlockPos from, BlockPos to) {
        return capture(level, from, to, state -> !state.isAir());
    }

    /** The blocks in the box whose state passes {@code include}. The box keeps its full size. */
    public static PortalVolume capture(Level level, BlockPos from, BlockPos to, Predicate<BlockState> include) {
        var min = min(from, to);
        int sx = extent(from.getX(), to.getX());
        int sy = extent(from.getY(), to.getY());
        int sz = extent(from.getZ(), to.getZ());
        var cells = new BitSet(sx * sy * sz);
        var cursor = new BlockPos.MutableBlockPos();
        for (int z = 0; z < sz; z++) {
            for (int y = 0; y < sy; y++) {
                for (int x = 0; x < sx; x++) {
                    cursor.set(min.getX() + x, min.getY() + y, min.getZ() + z);
                    if (include.test(level.getBlockState(cursor))) cells.set(index(x, y, z, sx, sy));
                }
            }
        }
        return new PortalVolume(level.dimension(), min, sx, sy, sz, cells);
    }

    /** Rebuilds a volume from {@link #toLongArray()}. For saving and network code. */
    public static PortalVolume fromLongArray(ResourceKey<Level> dimension, BlockPos origin, int sizeX, int sizeY, int sizeZ,
                                             long[] words) {
        checkSize(sizeX, sizeY, sizeZ);
        if (words.length > (sizeX * sizeY * sizeZ + 63) / 64) throw new IllegalArgumentException("Too many volume cells.");
        return new PortalVolume(dimension, origin, sizeX, sizeY, sizeZ, BitSet.valueOf(words));
    }

    private static int extent(int a, int b) {
        long span = Math.abs((long) a - b) + 1;
        if (span > MAX_SIDE) throw new IllegalArgumentException("A volume box exceeds " + MAX_SIDE + " blocks.");
        return (int) span;
    }

    private static void checkSize(int sx, int sy, int sz) {
        if (sx > MAX_SIDE || sy > MAX_SIDE || sz > MAX_SIDE || sx < 1 || sy < 1 || sz < 1) {
            throw new IllegalArgumentException("A volume box must be 1 to " + MAX_SIDE + " blocks on each side.");
        }
    }

    private static BlockPos min(BlockPos a, BlockPos b) {
        return new BlockPos(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()));
    }

    private static int index(int x, int y, int z, int sx, int sy) {
        return x + sx * (y + sy * z);
    }

    public ResourceKey<Level> dimension() {
        return dimension;
    }

    /** The box's minimum corner. */
    public BlockPos origin() {
        return origin;
    }

    public int sizeX() {
        return sizeX;
    }

    public int sizeY() {
        return sizeY;
    }

    public int sizeZ() {
        return sizeZ;
    }

    /** The box's maximum corner block. */
    public BlockPos farCorner() {
        return origin.offset(sizeX - 1, sizeY - 1, sizeZ - 1);
    }

    public AABB bounds() {
        return new AABB(origin.getX(), origin.getY(), origin.getZ(),
            origin.getX() + sizeX, origin.getY() + sizeY, origin.getZ() + sizeZ);
    }

    /** True if the world block is part of the volume. */
    public boolean contains(BlockPos block) {
        return containsLocal(block.getX() - origin.getX(), block.getY() - origin.getY(), block.getZ() - origin.getZ());
    }

    /** True if the block at this offset from {@link #origin()} is part of the volume. */
    public boolean containsLocal(int x, int y, int z) {
        return x >= 0 && y >= 0 && z >= 0 && x < sizeX && y < sizeY && z < sizeZ && cells.get(index(x, y, z, sizeX, sizeY));
    }

    public int cellCount() {
        return cells.cardinality();
    }

    public boolean isEmpty() {
        return cells.isEmpty();
    }

    /** Block faces with no volume block beside them: the surface the renderer draws. */
    public int faceCount() {
        return faces;
    }

    /** The volume's blocks in world coordinates. */
    public List<BlockPos> blocks() {
        var result = new ArrayList<BlockPos>(cellCount());
        for (int i = cells.nextSetBit(0); i >= 0; i = cells.nextSetBit(i + 1)) {
            int x = i % sizeX, y = i / sizeX % sizeY, z = i / (sizeX * sizeY);
            result.add(origin.offset(x, y, z));
        }
        return result;
    }

    /** The same cells with the box moved so its minimum corner is {@code origin}, in any dimension. */
    public PortalVolume movedTo(ResourceKey<Level> dimension, BlockPos origin) {
        return new PortalVolume(dimension, origin, sizeX, sizeY, sizeZ, (BitSet) cells.clone());
    }

    /** The cells packed in x, then y, then z order. Pass to {@link #fromLongArray} with the same box. */
    public long[] toLongArray() {
        return cells.toLongArray();
    }

    private int countFaces() {
        int count = 0;
        for (int i = cells.nextSetBit(0); i >= 0; i = cells.nextSetBit(i + 1)) {
            int x = i % sizeX, y = i / sizeX % sizeY, z = i / (sizeX * sizeY);
            if (!containsLocal(x - 1, y, z)) count++;
            if (!containsLocal(x + 1, y, z)) count++;
            if (!containsLocal(x, y - 1, z)) count++;
            if (!containsLocal(x, y + 1, z)) count++;
            if (!containsLocal(x, y, z - 1)) count++;
            if (!containsLocal(x, y, z + 1)) count++;
        }
        return count;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof PortalVolume volume && dimension.equals(volume.dimension) && origin.equals(volume.origin)
            && sizeX == volume.sizeX && sizeY == volume.sizeY && sizeZ == volume.sizeZ && cells.equals(volume.cells);
    }

    @Override
    public int hashCode() {
        return Objects.hash(dimension, origin, sizeX, sizeY, sizeZ, cells);
    }

    @Override
    public String toString() {
        return "PortalVolume[" + dimension.location() + " " + origin.toShortString() + " " + sizeX + "x" + sizeY + "x"
            + sizeZ + ", " + cellCount() + " blocks]";
    }
}
