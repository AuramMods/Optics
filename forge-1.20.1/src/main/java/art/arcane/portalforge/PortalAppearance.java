package art.arcane.portalforge;

import art.arcane.optics.shape.ShapeDescriptor;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;

record PortalAppearance(ShapeDescriptor shape, float amplitude, float speed) {
    static final float DEFAULT_AMPLITUDE = 0.16F;
    static final float DEFAULT_SPEED = 0.65F;
    static final float MAX_AMPLITUDE = art.arcane.portalforge.api.PortalEdge.MAX_AMPLITUDE;
    static final float MAX_SPEED = 8.0F;
    private static final PortalAppearance PLAIN = new PortalAppearance(ShapeDescriptor.FULL, 0, DEFAULT_SPEED);
    private static final PortalAppearance WISPY = new PortalAppearance(ShapeDescriptor.FULL, DEFAULT_AMPLITUDE, DEFAULT_SPEED);

    PortalAppearance {
        if (!Float.isFinite(amplitude) || amplitude < 0 || amplitude > MAX_AMPLITUDE
            || !Float.isFinite(speed) || speed < 0 || speed > MAX_SPEED) {
            throw new IllegalArgumentException("Portal amplitude or speed is out of range.");
        }
    }

    static PortalAppearance defaults(boolean wispy) {
        return wispy ? WISPY : PLAIN;
    }

    boolean wispy() {
        return amplitude > 0;
    }

    boolean needsExtension() {
        return !shape.isFull() || speed != DEFAULT_SPEED || wispy() && amplitude != DEFAULT_AMPLITUDE;
    }

    CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putByteArray("shape", shape.encode());
        tag.putFloat("amplitude", amplitude);
        tag.putFloat("speed", speed);
        return tag;
    }

    static PortalAppearance load(CompoundTag pair) {
        if (!pair.contains("appearance", Tag.TAG_COMPOUND)) return defaults(pair.getBoolean("wispy"));
        CompoundTag tag = pair.getCompound("appearance");
        return new PortalAppearance(ShapeDescriptor.decode(tag.getByteArray("shape")),
            tag.getFloat("amplitude"), tag.getFloat("speed"));
    }

    void write(FriendlyByteBuf buffer) {
        buffer.writeByteArray(shape.encode()).writeFloat(amplitude).writeFloat(speed);
    }

    static PortalAppearance read(FriendlyByteBuf buffer) {
        return new PortalAppearance(ShapeDescriptor.decode(buffer.readByteArray(ShapeDescriptor.MAX_BYTES)),
            buffer.readFloat(), buffer.readFloat());
    }
}
