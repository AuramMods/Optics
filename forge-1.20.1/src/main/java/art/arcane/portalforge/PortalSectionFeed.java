package art.arcane.portalforge;

import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Shares destination data and chunk tickets between observers on the server thread. */
final class PortalSectionFeed {
    private static final TicketType<ChunkPos> TICKET =
        TicketType.create("optics_portal_section", Comparator.comparingLong(ChunkPos::toLong));
    private static final int SECTION_BUDGET = 4;
    private static final int SECTIONS_PER_OBSERVER = 108;
    private static final int GRAPH_SECTIONS_PER_OBSERVER = 432;
    private static final int[] VIEW_LAYERS = {0, -1, 1};

    private final Map<ServerPlayer, Set<PortalSection.Key>> demand = new IdentityHashMap<>();
    private final LinkedHashMap<PortalSection.Key, Watch> watches = new LinkedHashMap<>();
    private final LinkedHashSet<PortalSection.Key> firstCenters = new LinkedHashSet<>();
    private final Map<Lease, Integer> leases = new HashMap<>();
    private final SimpleChannel channel;
    private final PortalKinetics kinetics = new PortalKinetics();
    private long revision;

    PortalSectionFeed(SimpleChannel channel) {
        this.channel = channel;
    }

    List<PortalViews.Root> update(ServerPlayer player, List<PortalViews.Root> roots, boolean nested) {
        if (roots.isEmpty() && !demand.containsKey(player)) {
            return List.of();
        }
        Set<PortalSection.Key> wanted = new LinkedHashSet<>();
        var active = new ArrayList<PortalViews.Root>();
        var destinations = new LinkedHashMap<PortalSection.Key, ServerLevel>();
        var server = player.serverLevel().getServer();
        long tick = server.overworld().getGameTime();
        for (PortalViews.Root root : roots) {
            var target = root.target().opening();
            ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, target.dimension()));
            if (level == null) {
                continue;
            }
            destinations.putIfAbsent(new PortalSection.Key(target.dimension(), SectionPos.asLong(root.destinationBlock(tick))), level);
            active.add(root);
        }
        // Centers are necessary to start a nested view and have priority over another view's outer ring.
        wanted.addAll(destinations.keySet());
        int limit = nested ? GRAPH_SECTIONS_PER_OBSERVER : SECTIONS_PER_OBSERVER;
        for (var entry : destinations.entrySet()) {
            if (wanted.size() >= limit) break;
            addViewSections(wanted, entry.getValue(), SectionPos.of(entry.getKey().section()), limit);
        }
        active.removeIf(root -> !wanted.contains(new PortalSection.Key(root.target().opening().dimension(),
            SectionPos.asLong(root.destinationBlock(tick)))));
        Set<PortalSection.Key> previous = demand.getOrDefault(player, Set.of());
        if (wanted.equals(previous)) {
            return active;
        }
        for (PortalSection.Key key : previous) {
            if (!wanted.contains(key)) {
                detach(player, key);
                send(player, new Drop(key));
            }
        }
        for (PortalSection.Key key : wanted) {
            if (!previous.contains(key)) {
                ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, key.dimension()));
                attach(player, key, level);
            }
        }
        for (var key : destinations.keySet()) {
            var watch = watches.get(key);
            if (watch != null && watch.section == null) firstCenters.add(key);
        }
        if (wanted.isEmpty()) {
            demand.remove(player);
        } else {
            demand.put(player, wanted);
        }
        return active;
    }

    private static void addViewSections(Set<PortalSection.Key> out, ServerLevel level, SectionPos center, int limit) {
        int lowest = Math.max(level.getMinSection(), center.y() - 1);
        int highest = Math.min(level.getMaxSection() - 1, center.y() + 1);
        for (int offset : VIEW_LAYERS) {
            int dy = center.y() + offset;
            if (dy < lowest || dy > highest) continue;
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (out.size() >= limit) {
                        return;
                    }
                    out.add(new PortalSection.Key(level.dimension().location(),
                        SectionPos.asLong(center.x() + dx, dy, center.z() + dz)));
                }
            }
        }
    }

    void tick() {
        int remaining = Math.min(SECTION_BUDGET, watches.size());
        int first = Math.min(Math.min(remaining, SECTION_BUDGET / 2), firstCenters.size());
        for (int i = 0; i < first; i++) {
            var iterator = firstCenters.iterator();
            var key = iterator.next();
            iterator.remove();
            var watch = watches.remove(key);
            watches.put(key, watch);
            if (!capture(key, watch)) firstCenters.add(key);
        }
        for (int i = first; i < remaining; i++) {
            var iterator = watches.entrySet().iterator();
            var entry = iterator.next();
            var key = entry.getKey();
            var watch = entry.getValue();
            iterator.remove();
            watches.put(key, watch);
            if (capture(key, watch)) firstCenters.remove(key);
        }
    }

    private boolean capture(PortalSection.Key key, Watch watch) {
        var position = SectionPos.of(key.section());
        ServerLevel level = watch.lease.level();
        var chunk = level.getChunkSource().getChunkNow(position.x(), position.z());
        if (chunk == null) return false;
        var brick = PortalSection.capture(level, chunk, position);
        if (watch.section == null || !watch.section.brick().equals(brick)) {
            watch.section = new PortalSection(key, ++revision, brick);
            for (ServerPlayer player : watch.observers) {
                send(player, watch.section);
            }
        }
        var motion = kinetics.capture(chunk, position);
        if (!motion.equals(watch.motion)) {
            watch.motion = motion;
            var frame = new PortalKinetics.Frame(key, motion);
            watch.observers.forEach(player -> kinetics.send(player, frame));
        }
        return true;
    }

    void forget(ServerPlayer player) {
        var previous = demand.remove(player);
        if (previous != null) {
            for (PortalSection.Key key : previous) {
                detach(player, key);
            }
        }
    }

    void clear() {
        for (Lease lease : leases.keySet()) {
            lease.level().getChunkSource().removeRegionTicket(TICKET, lease.pos(), 0, lease.pos());
        }
        demand.clear();
        watches.clear();
        firstCenters.clear();
        leases.clear();
    }

    private void attach(ServerPlayer player, PortalSection.Key key, ServerLevel level) {
        Watch watch = watches.computeIfAbsent(key, ignored -> {
            Lease lease = new Lease(level, SectionPos.of(key.section()).chunk());
            if (leases.merge(lease, 1, Integer::sum) == 1) {
                level.getChunkSource().addRegionTicket(TICKET, lease.pos(), 0, lease.pos());
            }
            return new Watch(lease);
        });
        watch.observers.add(player);
        if (watch.section != null) {
            send(player, watch.section);
            if (!watch.motion.isEmpty()) kinetics.send(player, new PortalKinetics.Frame(key, watch.motion));
        }
    }

    private void detach(ServerPlayer player, PortalSection.Key key) {
        Watch watch = watches.get(key);
        watch.observers.remove(player);
        if (watch.observers.isEmpty()) {
            watches.remove(key);
            firstCenters.remove(key);
            Lease lease = watch.lease;
            if (leases.compute(lease, (ignored, count) -> count == 1 ? null : count - 1) == null) {
                lease.level().getChunkSource().removeRegionTicket(TICKET, lease.pos(), 0, lease.pos());
            }
        }
    }

    private void send(ServerPlayer player, Object message) {
        channel.send(PacketDistributor.PLAYER.with(() -> player), message);
    }

    record Drop(PortalSection.Key key) {}

    private record Lease(ServerLevel level, ChunkPos pos) {}

    private static final class Watch {
        private final Lease lease;
        private final Set<ServerPlayer> observers = new HashSet<>();
        private PortalSection section;
        private Map<Integer, PortalKinetics.Motion> motion = Map.of();

        private Watch(Lease lease) {
            this.lease = lease;
        }
    }
}
