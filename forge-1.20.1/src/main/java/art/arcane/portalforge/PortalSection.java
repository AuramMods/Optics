package art.arcane.portalforge;

import art.arcane.optics.stream.Brick;
import art.arcane.optics.stream.BrickCodec;
import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.optics.stream.ViewStreamProtocolException;
import art.arcane.optics.stream.ViewStreamReader;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;

record PortalSection(Key key, long revision, Brick brick) {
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
