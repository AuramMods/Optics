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
    static PortalSection refresh(PortalSection previous, Key key, long nextRevision, Brick brick) {
        return previous != null && previous.key.equals(key) && previous.brick.equals(brick)
            ? previous : new PortalSection(key, nextRevision, brick);
    }

    static boolean sameInputs(PortalSection[] retained, PortalSection[] incoming) {
        if (retained.length != incoming.length) return false;
        for (int slot = 0; slot < retained.length; slot++) {
            var previous = retained[slot];
            var current = incoming[slot];
            if (previous == current) continue;
            if (previous == null || current == null || !previous.key.equals(current.key) || !previous.brick.equals(current.brick)) return false;
        }
        return true;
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
