package art.arcane.portalforge;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Optional flat link discovery and scene demand alongside the original root-view channel. */
final class PortalGraph {
    private static final String VERSION = "1";
    private static final int MAX_LINKS = 4096;
    static final int MAX_DEMAND = 128;
    private static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder
        .named(ResourceLocation.tryParse(OpticsPortals.ID + ":graph"))
        .networkProtocolVersion(() -> VERSION)
        .clientAcceptedVersions(NetworkRegistry.acceptMissingOr(VERSION))
        .serverAcceptedVersions(NetworkRegistry.acceptMissingOr(VERSION))
        .simpleChannel();

    private final Map<ServerPlayer, Observer> observers = new IdentityHashMap<>();
    private final Map<UUID, List<PortalViews.Root>> neighborhoods = new HashMap<>();
    private long storeRevision = -1;
    private long revision;

    PortalGraph() {
        CHANNEL.messageBuilder(Snapshot.class, 0, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(Snapshot::write)
            .decoder(Snapshot::read)
            .consumerMainThread((graph, context) -> {
                ClientPortalViews.replaceGraph(graph);
                context.get().setPacketHandled(true);
            }).add();
        CHANNEL.messageBuilder(Demand.class, 1, NetworkDirection.PLAY_TO_SERVER)
            .encoder(Demand::write)
            .decoder(Demand::read)
            .consumerMainThread((demand, context) -> {
                var observer = observers.get(context.get().getSender());
                if (observer != null && observer.snapshot != null && observer.snapshot.revision() == demand.revision()) {
                    observer.demand = demand.sources();
                }
                context.get().setPacketHandled(true);
            }).add();
    }

    static void request(long revision, Set<UUID> sources) {
        CHANNEL.sendToServer(new Demand(revision, sources));
    }

    List<PortalViews.Root> refresh(ServerPlayer player, PortalStore store, List<PortalViews.Root> roots) {
        if (roots.isEmpty() && !observers.containsKey(player)) {
            return roots;
        }
        if (!CHANNEL.isRemotePresent(player.connection.connection)) {
            return roots;
        }
        if (storeRevision != store.revision()) {
            neighborhoods.clear();
            storeRevision = store.revision();
        }
        var observer = observers.computeIfAbsent(player, ignored -> new Observer());
        var dimension = player.serverLevel().dimension().location();
        if (roots.isEmpty() && observer.snapshot != null && observer.snapshot.dimension().equals(dimension)
            && observer.snapshot.links().isEmpty()) return roots;
        var accepted = new LinkedHashMap<UUID, PortalViews.Root>();
        var offered = new LinkedHashMap<UUID, PortalViews.Root>();
        var frontier = new ArrayDeque<>(roots);
        while (!frontier.isEmpty()) {
            var next = frontier.removeFirst();
            if (accepted.putIfAbsent(next.source().id(), next) != null) continue;
            var exit = next.target();
            var links = neighborhoods.computeIfAbsent(exit.id(), ignored -> PortalViews.nearby(store,
                exit.opening().dimension(), Vec3.atCenterOf(exit.opening().origin()), PortalViews.MAX_ROOTS));
            for (var link : links) {
                UUID source = link.source().id();
                if (source.equals(exit.id())) continue;
                if (offered.size() < MAX_LINKS) offered.putIfAbsent(source, link);
                if (observer.demand.contains(source) && !accepted.containsKey(source)) frontier.addLast(link);
            }
        }
        var links = offered.values().stream().sorted(Comparator.comparing(link -> link.source().id())).toList();
        if (observer.snapshot == null || !observer.snapshot.dimension().equals(dimension)
            || !observer.snapshot.links().equals(links)) {
            observer.snapshot = new Snapshot(++revision, dimension, links);
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), observer.snapshot);
        }
        return new ArrayList<>(accepted.values());
    }

    void forget(ServerPlayer player) {
        observers.remove(player);
    }

    void clear() {
        observers.clear();
        neighborhoods.clear();
        storeRevision = -1;
    }

    private static final class Observer {
        private Snapshot snapshot;
        private Set<UUID> demand = Set.of();
    }

    record Snapshot(long revision, ResourceLocation dimension, List<PortalViews.Root> links) {
        private void write(FriendlyByteBuf buffer) {
            buffer.writeVarLong(revision).writeResourceLocation(dimension).writeVarInt(links.size());
            links.forEach(link -> PortalViews.Snapshot.writeLink(buffer, link));
        }

        private static Snapshot read(FriendlyByteBuf buffer) {
            long revision = buffer.readVarLong();
            var dimension = buffer.readResourceLocation();
            int count = buffer.readVarInt();
            if (count < 0 || count > MAX_LINKS) throw new IllegalArgumentException("Invalid portal graph size " + count);
            var sources = new HashSet<UUID>();
            var links = new ArrayList<PortalViews.Root>(count);
            for (int i = 0; i < count; i++) {
                var link = PortalViews.Snapshot.readLink(buffer);
                if (!sources.add(link.source().id())) throw new IllegalArgumentException("Duplicate portal graph source");
                links.add(link);
            }
            return new Snapshot(revision, dimension, List.copyOf(links));
        }
    }

    private record Demand(long revision, Set<UUID> sources) {
        private void write(FriendlyByteBuf buffer) {
            buffer.writeVarLong(revision).writeVarInt(sources.size());
            sources.forEach(buffer::writeUUID);
        }

        private static Demand read(FriendlyByteBuf buffer) {
            long revision = buffer.readVarLong();
            int count = buffer.readVarInt();
            if (count < 0 || count > MAX_DEMAND) throw new IllegalArgumentException("Invalid portal graph demand " + count);
            var sources = new HashSet<UUID>();
            for (int i = 0; i < count; i++) sources.add(buffer.readUUID());
            return new Demand(revision, Set.copyOf(sources));
        }
    }
}
