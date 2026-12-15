package art.arcane.portalforge.api;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;

import java.util.Objects;
import java.util.UUID;

public record PortalMount(UUID vessel, BlockPos support) {
    public PortalMount {
        Objects.requireNonNull(vessel);
        support = support.immutable();
    }

    public void save(CompoundTag parent) {
        var tag = new CompoundTag();
        tag.putUUID("vessel", vessel);
        tag.put("support", NbtUtils.writeBlockPos(support));
        parent.put("mount", tag);
    }

    public static PortalMount load(CompoundTag parent) {
        if (!parent.contains("mount")) return null;
        var tag = parent.getCompound("mount");
        var pos = tag.getCompound("support");
        if (!pos.contains("X") || !pos.contains("Y") || !pos.contains("Z"))
            throw new IllegalArgumentException("Missing vessel support coordinates");
        return new PortalMount(tag.getUUID("vessel"), NbtUtils.readBlockPos(pos));
    }
}
