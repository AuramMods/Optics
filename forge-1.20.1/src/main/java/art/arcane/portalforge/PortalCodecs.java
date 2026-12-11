package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalEasing;
import art.arcane.portalforge.api.PortalMotion;
import art.arcane.portalforge.api.PortalPlacement;
import art.arcane.portalforge.api.PortalRepeat;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;

/** Save and network formats for API values that internal records carry. */
final class PortalCodecs {
    private PortalCodecs() {}

    static CompoundTag saveMotion(PortalMotion motion) {
        var tag = new CompoundTag();
        tag.put("from", savePlacement(motion.from()));
        tag.put("to", savePlacement(motion.to()));
        tag.putLong("start", motion.startTick());
        tag.putInt("duration", motion.durationTicks());
        tag.putString("easing", motion.easing().name());
        tag.putString("repeat", motion.repeat().name());
        return tag;
    }

    static PortalMotion loadMotion(CompoundTag tag) {
        return new PortalMotion(loadPlacement(tag.getCompound("from")), loadPlacement(tag.getCompound("to")),
            tag.getLong("start"), tag.getInt("duration"), PortalEasing.valueOf(tag.getString("easing")),
            PortalRepeat.valueOf(tag.getString("repeat")));
    }

    private static CompoundTag savePlacement(PortalPlacement placement) {
        var tag = new CompoundTag();
        tag.putDouble("x", placement.x());
        tag.putDouble("y", placement.y());
        tag.putDouble("z", placement.z());
        tag.putFloat("yaw", placement.yaw());
        tag.putFloat("pitch", placement.pitch());
        tag.putFloat("roll", placement.roll());
        return tag;
    }

    private static PortalPlacement loadPlacement(CompoundTag tag) {
        return new PortalPlacement(tag.getDouble("x"), tag.getDouble("y"), tag.getDouble("z"),
            tag.getFloat("yaw"), tag.getFloat("pitch"), tag.getFloat("roll"));
    }

    static void writeMotion(FriendlyByteBuf buffer, PortalMotion motion) {
        buffer.writeBoolean(motion.isRest());
        if (motion.isRest()) return;
        boolean animated = motion.durationTicks() != 0;
        buffer.writeBoolean(animated);
        writePlacement(buffer, motion.to());
        if (!animated) return;
        writePlacement(buffer, motion.from());
        buffer.writeVarLong(motion.startTick());
        buffer.writeVarInt(motion.durationTicks());
        buffer.writeEnum(motion.easing());
        buffer.writeEnum(motion.repeat());
    }

    static PortalMotion readMotion(FriendlyByteBuf buffer) {
        if (buffer.readBoolean()) return PortalMotion.REST;
        boolean animated = buffer.readBoolean();
        var to = readPlacement(buffer);
        if (!animated) return PortalMotion.hold(to);
        var from = readPlacement(buffer);
        return new PortalMotion(from, to, buffer.readVarLong(), buffer.readVarInt(), buffer.readEnum(PortalEasing.class),
            buffer.readEnum(PortalRepeat.class));
    }

    private static void writePlacement(FriendlyByteBuf buffer, PortalPlacement placement) {
        buffer.writeDouble(placement.x()).writeDouble(placement.y()).writeDouble(placement.z());
        buffer.writeFloat(placement.yaw()).writeFloat(placement.pitch()).writeFloat(placement.roll());
    }

    private static PortalPlacement readPlacement(FriendlyByteBuf buffer) {
        return new PortalPlacement(buffer.readDouble(), buffer.readDouble(), buffer.readDouble(),
            buffer.readFloat(), buffer.readFloat(), buffer.readFloat());
    }
}
