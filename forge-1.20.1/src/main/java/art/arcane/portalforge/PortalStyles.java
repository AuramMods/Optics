package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalInstability;
import art.arcane.portalforge.api.PortalRenderStyle;
import art.arcane.portalforge.api.PortalStyleState;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Owned by the world's PortalStore. Null is the internal key for the server default. */
final class PortalStyles {
    private record Entry(PortalRenderStyle override, long baseRevision, PortalInstability signal, long signalRevision) {}
    private static final Entry EMPTY = new Entry(null, 0, null, 0);
    private final Map<UUID, Entry> entries = new HashMap<>();
    private long revision;

    PortalStyleState get(UUID id) {
        var entry = entries.getOrDefault(id, EMPTY);
        var defaults = entries.getOrDefault(null, EMPTY);
        boolean inherited = entry.override == null && id != null;
        var style = inherited ? defaults.override : entry.override;
        long baseRevision = inherited ? Math.max(defaults.baseRevision, entry.baseRevision) : entry.baseRevision;
        return new PortalStyleState(style == null ? PortalRenderStyle.ADAPTIVE : style, inherited,
            baseRevision, Optional.ofNullable(entry.signal), entry.signalRevision);
    }

    boolean set(UUID id, PortalRenderStyle style) {
        if (id == null && PortalRenderStyle.ADAPTIVE.equals(style)) style = null;
        var entry = entries.getOrDefault(id, EMPTY);
        if (Objects.equals(entry.override, style)) return false;
        entries.put(id, new Entry(style, ++revision, entry.signal, entry.signalRevision));
        return true;
    }

    boolean signal(UUID id, PortalInstability signal) {
        var entry = entries.getOrDefault(id, EMPTY);
        if (Objects.equals(entry.signal, signal)) return false;
        entries.put(id, new Entry(entry.override, entry.baseRevision, signal, ++revision));
        return true;
    }

    void remove(UUID id) { entries.remove(id); }

    void load(CompoundTag root) {
        revision = root.getLong("revision");
        for (var item : root.getList("entries", Tag.TAG_COMPOUND)) {
            var tag = (CompoundTag) item;
            var id = tag.hasUUID("id") ? tag.getUUID("id") : null;
            var style = tag.contains("style") ? PortalStyleCodec.read(tag.getCompound("style")) : null;
            var signal = tag.contains("signal") ? PortalStyleCodec.readSignal(tag.getCompound("signal")) : null;
            entries.put(id, new Entry(style, tag.getLong("baseRevision"), signal, tag.getLong("signalRevision")));
        }
    }

    void save(CompoundTag parent) {
        if (entries.isEmpty()) return;
        var root = new CompoundTag();
        var list = new ListTag();
        entries.forEach((id, entry) -> {
            var tag = new CompoundTag();
            if (id != null) tag.putUUID("id", id);
            if (entry.override != null) tag.put("style", PortalStyleCodec.write(entry.override));
            if (entry.signal != null) tag.put("signal", PortalStyleCodec.writeSignal(entry.signal));
            tag.putLong("baseRevision", entry.baseRevision);
            tag.putLong("signalRevision", entry.signalRevision);
            list.add(tag);
        });
        root.put("entries", list);
        root.putLong("revision", revision);
        parent.put("renderStyles", root);
    }
}
