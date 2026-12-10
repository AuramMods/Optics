package art.arcane.portalforge;

import art.arcane.optics.portal.PortalRegistry;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

final class PortalStore extends SavedData {
    private final Map<UUID, PortalPair> pairs = new LinkedHashMap<>();
    private final Map<UUID, UUID> firstBySecond = new LinkedHashMap<>();
    private final PortalRegistry<ResourceLocation> registry = new PortalRegistry<>();
    private long revision;

    static PortalStore get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(PortalStore::load, PortalStore::new,
            OpticsPortals.ID);
    }

    PortalRegistry<ResourceLocation> registry() {
        return registry;
    }

    int pairCount() {
        return pairs.size();
    }

    long revision() {
        return revision;
    }

    PortalViews.Root link(UUID id) {
        PortalPair pair = find(id);
        return pair.first().id().equals(id) ? new PortalViews.Root(pair.first(), pair.second(), pair.wispy())
            : new PortalViews.Root(pair.second(), pair.first(), pair.wispy());
    }

    PortalPair find(UUID id) {
        return pairs.get(firstBySecond.getOrDefault(id, id));
    }

    PortalPair create(MinecraftServer server, PortalPair.Opening first, PortalPair.Opening second, boolean wispy) {
        validateOpening(server, first);
        validateOpening(server, second);
        PortalPair pair = PortalPair.create(first, second, wispy);
        add(pair);
        setDirty();
        return pair;
    }

    private static void validateOpening(MinecraftServer server, PortalPair.Opening opening) {
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, opening.dimension()));
        if (level == null || !level.isInWorldBounds(opening.origin()) || !level.isInWorldBounds(opening.farCorner())
            || !level.getWorldBorder().isWithinBounds(opening.origin())
            || !level.getWorldBorder().isWithinBounds(opening.farCorner())) {
            throw new IllegalArgumentException("The opening is outside the destination world's bounds.");
        }
    }

    private void add(PortalPair pair) {
        PortalPair.End first = pair.first();
        PortalPair.End second = pair.second();
        if (find(first.id()) != null || find(second.id()) != null) {
            throw new IllegalArgumentException("Duplicate portal endpoint ID.");
        }
        var a = first.opening().definition(first.id(), second.id(), pair.appearance().shape());
        var b = second.opening().definition(second.id(), first.id(), pair.appearance().shape());
        registry.add(first.opening().dimension(), a);
        registry.add(second.opening().dimension(), b);
        pairs.put(first.id(), pair);
        firstBySecond.put(second.id(), first.id());
        revision++;
    }

    void setAppearance(PortalPair pair, PortalAppearance appearance) {
        if (pair.appearance().equals(appearance)) return;
        if (!pair.appearance().shape().equals(appearance.shape())) {
            var first = pair.first();
            var second = pair.second();
            var a = first.opening().definition(first.id(), second.id(), appearance.shape());
            var b = second.opening().definition(second.id(), first.id(), appearance.shape());
            registry.remove(first.id());
            registry.remove(second.id());
            registry.add(first.opening().dimension(), a);
            registry.add(second.opening().dimension(), b);
        }
        pairs.put(pair.first().id(), new PortalPair(pair.first(), pair.second(), appearance));
        revision++;
        setDirty();
    }

    void remove(PortalPair pair) {
        registry.remove(pair.first().id());
        registry.remove(pair.second().id());
        pairs.remove(pair.first().id());
        firstBySecond.remove(pair.second().id());
        revision++;
        setDirty();
    }

    private static PortalStore load(CompoundTag tag) {
        PortalStore store = new PortalStore();
        ListTag saved = tag.getList("pairs", Tag.TAG_COMPOUND);
        for (int i = 0; i < saved.size(); i++) {
            store.add(PortalPair.load(saved.getCompound(i)));
        }
        return store;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        ListTag saved = new ListTag();
        for (PortalPair pair : pairs.values()) {
            saved.add(pair.save());
        }
        tag.put("pairs", saved);
        return tag;
    }
}
