package art.arcane.portalforge;

import art.arcane.optics.stream.Brick;
import art.arcane.optics.stream.BrickCodec;
import art.arcane.optics.stream.ViewStreamLimits;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.Arrays;
import java.util.BitSet;

/** Detached packet palette, padded storage words and effective light for one watch generation. */
record PortalSectionInput(byte[] blocks, byte[] blockLight, byte[] skyLight, BitSet airIds) {
    private static final byte[] EMPTY = new byte[0];
    private static final byte[] DARK = new byte[DataLayer.SIZE];
    private static final byte[] FULL = new byte[DataLayer.SIZE];
    static { Arrays.fill(FULL, (byte) 0xff); }

    static final class Sampler implements AutoCloseable {
        private final FriendlyByteBuf palette = new FriendlyByteBuf(Unpooled.buffer());
        private final byte[] implicitSky = new byte[DataLayer.SIZE];
        private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        private final BitSet airIds = new BitSet();

        Sampler() {
            for (var state : Block.BLOCK_STATE_REGISTRY) {
                if (state.isAir()) airIds.set(Block.getId(state));
            }
        }

        PortalSectionInput sample(ServerLevel level, LevelChunk chunk, SectionPos pos, PortalSectionInput previous) {
            var section = chunk.getSection(chunk.getSectionIndexFromSectionY(pos.y()));
            byte[] cells = EMPTY;
            if (!section.hasOnlyAir()) {
                palette.clear();
                section.getStates().write(palette);
                int end = palette.writerIndex();
                byte[] bytes = palette.array();
                int start = palette.arrayOffset();
                cells = previous != null && Arrays.equals(previous.blocks, 0, previous.blocks.length,
                    bytes, start, start + end) ? previous.blocks : Arrays.copyOfRange(bytes, start, start + end);
            }
            var light = level.getLightEngine();
            var block = light.getLayerListener(LightLayer.BLOCK).getDataLayerData(pos);
            var sky = light.getLayerListener(LightLayer.SKY).getDataLayerData(pos);
            byte[] blockBytes = null;
            byte[] skyBytes = null;
            if (block != null || sky != null || level.dimensionType().hasSkyLight()) {
                blockBytes = detach(block == null ? DARK : bytes(block), previous == null ? null : previous.blockLight);
                skyBytes = detach(sky == null ? implicitSky(level, chunk, pos) : bytes(sky),
                    previous == null ? null : previous.skyLight);
            }
            if (previous != null && cells == previous.blocks && blockBytes == previous.blockLight
                    && skyBytes == previous.skyLight) return previous;
            return new PortalSectionInput(cells, blockBytes, skyBytes, airIds);
        }

        private static byte[] bytes(DataLayer layer) {
            if (layer.isDefinitelyFilledWith(0)) return DARK;
            if (layer.isDefinitelyFilledWith(15)) return FULL;
            return layer.isDefinitelyHomogenous() ? layer.copy().getData() : layer.getData();
        }

        private static byte[] detach(byte[] current, byte[] previous) {
            if (Arrays.equals(current, previous)) return previous;
            return current == DARK || current == FULL ? current : current.clone();
        }

        private byte[] implicitSky(ServerLevel level, LevelChunk chunk, SectionPos section) {
            if (!level.dimensionType().hasSkyLight()) return DARK;
            if (section.minBlockY() >= chunk.getSkyLightSources().getHighestLowestSourceY()) return FULL;
            var listener = level.getLightEngine().getLayerListener(LightLayer.SKY);
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x += 2) {
                    cursor.set(section.minBlockX() + x, section.minBlockY(), section.minBlockZ() + z);
                    int low = listener.getLightValue(cursor);
                    int high = listener.getLightValue(cursor.move(1, 0, 0));
                    implicitSky[z * 8 + x / 2] = (byte) (low | high << 4);
                }
            }
            for (int y = 1; y < 16; y++) System.arraycopy(implicitSky, 0, implicitSky, y * 128, 128);
            return implicitSky;
        }

        @Override public void close() { palette.release(); }
    }

    Brick pack() {
        if (blocks.length == 0) return lit(Brick.empty(0));
        var buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(blocks));
        try {
            int bits = buf.readUnsignedByte();
            if (bits == 0) return lit(Brick.single(0, normalized(buf.readVarInt())));

            // Vanilla's network block palette is local through eight bits. Larger entries
            // already contain registry IDs. Words are padded, with x changing fastest.
            int[] ids = bits <= 8 ? new int[buf.readVarInt()] : null;
            if (ids != null) {
                for (int i = 0; i < ids.length; i++) ids[i] = normalized(buf.readVarInt());
            }
            int words = buf.readVarInt();
            int[] cells = new int[ViewStreamLimits.BRICK_CELLS];
            int perWord = Long.SIZE / bits;
            long mask = (1L << bits) - 1;
            int i = 0;
            for (int w = 0; w < words; w++) {
                long word = buf.readLong();
                int end = Math.min(i + perWord, cells.length);
                while (i < end) {
                    int id = (int) (word & mask);
                    cells[i++] = ids == null ? normalized(id) : ids[id];
                    word >>>= bits;
                }
            }
            return lit(BrickCodec.pack(0, cells));
        } finally {
            buf.release();
        }
    }

    Brick lit(Brick cells) {
        return cells.withLight(blockLight, skyLight);
    }

    private int normalized(int id) { return id < 0 || airIds.get(id) ? 0 : id; }
}
