package art.arcane.portalforge;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Delivers extended portal styles alongside the unchanged root and graph protocols. */
final class PortalAppearanceFeed {
    private static final int BATCH_SIZE = 32;
    private static final String VERSION = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder
        .named(ResourceLocation.tryParse(OpticsPortals.ID + ":appearance"))
        .networkProtocolVersion(() -> VERSION)
        .clientAcceptedVersions(NetworkRegistry.acceptMissingOr(VERSION))
        .serverAcceptedVersions(NetworkRegistry.acceptMissingOr(VERSION))
        .simpleChannel();

    private final Map<ServerPlayer, Map<UUID, PortalAppearance>> sent = new IdentityHashMap<>();

    PortalAppearanceFeed() {
        CHANNEL.messageBuilder(Batch.class, 0, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(Batch::write)
            .decoder(Batch::read)
            .consumerMainThread((batch, context) -> {
                batch.changes().forEach(change -> ClientPortalViews.updateAppearance(change.source(), change.appearance()));
                context.get().setPacketHandled(true);
            }).add();
    }

    void refresh(ServerPlayer player, PortalStore store, List<PortalViews.Root> roots, List<PortalViews.Root> watched) {
        if (!CHANNEL.isRemotePresent(player.connection.connection)) return;
        var previous = sent.getOrDefault(player, Map.of());
        if (previous.isEmpty() && roots.isEmpty() && watched.isEmpty()) return;
        var next = new HashMap<UUID, PortalAppearance>();
        collect(store, roots, next);
        collect(store, watched, next);
        if (previous.equals(next)) return;

        var changes = new ArrayList<Change>();
        previous.forEach((id, appearance) -> {
            if (!next.containsKey(id)) changes.add(new Change(id, null));
        });
        next.forEach((id, appearance) -> {
            if (!appearance.equals(previous.get(id))) changes.add(new Change(id, appearance));
        });
        for (int i = 0; i < changes.size(); i += BATCH_SIZE) {
            var batch = new Batch(List.copyOf(changes.subList(i, Math.min(i + BATCH_SIZE, changes.size()))));
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), batch);
        }
        if (next.isEmpty()) sent.remove(player);
        else sent.put(player, next);
    }

    private static void collect(PortalStore store, List<PortalViews.Root> views, Map<UUID, PortalAppearance> out) {
        for (var link : views) {
            if (link.volume() != null || link.workshop() != null) continue;
            var id = link.source().id();
            var pair = store.find(id);
            if (pair == null) continue;
            var appearance = pair.appearance();
            if (appearance.needsExtension()) out.put(id, appearance);
        }
    }

    void forget(ServerPlayer player) {
        sent.remove(player);
    }

    void clear() {
        sent.clear();
    }

    private record Change(UUID source, PortalAppearance appearance) {}

    private record Batch(List<Change> changes) {
        void write(FriendlyByteBuf buffer) {
            buffer.writeVarInt(changes.size());
            for (var change : changes) {
                buffer.writeUUID(change.source()).writeBoolean(change.appearance() != null);
                if (change.appearance() != null) change.appearance().write(buffer);
            }
        }

        static Batch read(FriendlyByteBuf buffer) {
            int size = buffer.readVarInt();
            if (size < 0 || size > BATCH_SIZE) throw new IllegalArgumentException("Invalid portal style count " + size);
            var changes = new ArrayList<Change>(size);
            for (int i = 0; i < size; i++) {
                var source = buffer.readUUID();
                changes.add(new Change(source, buffer.readBoolean() ? PortalAppearance.read(buffer) : null));
            }
            return new Batch(changes);
        }
    }
}
