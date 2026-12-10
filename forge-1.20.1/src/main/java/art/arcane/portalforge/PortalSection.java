package art.arcane.portalforge;

import art.arcane.optics.stream.Brick;
import art.arcane.optics.stream.BrickCodec;
import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.optics.stream.ViewStreamProtocolException;
import art.arcane.optics.stream.ViewStreamReader;
import net.minecraft.core.SectionPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;

record PortalSection(Key key, long revision, Brick brick) {
    static Brick capture(ServerLevel level, LevelChunk chunk, SectionPos position) {
        var section = chunk.getSection(chunk.getSectionIndexFromSectionY(position.y()));
        Brick blocks;
        if (section.hasOnlyAir()) {
            blocks = Brick.empty(0);
        } else {
            int[] stateIds = new int[ViewStreamLimits.BRICK_CELLS];
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        var state = section.getBlockState(x, y, z);
                        if (!state.isAir()) {
                            stateIds[ViewStreamLimits.brickCellIndex(x, y, z)] = Block.getId(state);
                        }
                    }
                }
            }
            blocks = BrickCodec.pack(0, stateIds);
        }
        var light = level.getLightEngine();
        var block = light.getLayerListener(LightLayer.BLOCK).getDataLayerData(position);
        var sky = light.getLayerListener(LightLayer.SKY).getDataLayerData(position);
        if (block == null && sky == null) {
            return blocks;
        }
        return blocks.withLight(
            block == null ? new byte[ViewStreamLimits.LIGHT_NIBBLE_BYTES] : block.copy().getData(),
            sky == null ? new byte[ViewStreamLimits.LIGHT_NIBBLE_BYTES] : sky.copy().getData());
    }

    void write(FriendlyByteBuf buffer) {
        key.write(buffer);
        buffer.writeVarLong(revision);
        try {
            buffer.writeByteArray(BrickCodec.body(brick));
        } catch (ViewStreamProtocolException failure) {
            throw new IllegalArgumentException("Cannot encode portal section " + key, failure);
        }
    }

    static PortalSection read(FriendlyByteBuf buffer) {
        Key key = Key.read(buffer);
        long revision = buffer.readVarLong();
        if (revision <= 0) {
            throw new IllegalArgumentException("Invalid portal section revision " + revision);
        }
        try {
            var body = new ViewStreamReader(buffer.readByteArray(ViewStreamLimits.MAX_BRICK_BYTES));
            Brick brick = BrickCodec.readBody(body, 0, id -> Block.BLOCK_STATE_REGISTRY.byId(id) != null);
            body.expectEnd();
            return new PortalSection(key, revision, brick);
        } catch (ViewStreamProtocolException failure) {
            throw new IllegalArgumentException("Invalid portal section " + key, failure);
        }
    }

    record Key(ResourceLocation dimension, long section) {
        void write(FriendlyByteBuf buffer) {
            buffer.writeResourceLocation(dimension);
            buffer.writeLong(section);
        }

        static Key read(FriendlyByteBuf buffer) {
            return new Key(buffer.readResourceLocation(), buffer.readLong());
        }
    }
}
