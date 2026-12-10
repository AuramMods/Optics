package art.arcane.portalforge;

import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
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

    private final Map<ServerPlayer, Set<PortalSection.Key>> demand = new IdentityHashMap<>();
    private final LinkedHashMap<PortalSection.Key, Watch> watches = new LinkedHashMap<>();
    private final Map<Lease, Integer> leases = new HashMap<>();
    private final SimpleChannel channel;
    private long revision;

    PortalSectionFeed(SimpleChannel channel) {
        this.channel = channel;
    }

    List<PortalViews.Root> update(ServerPlayer player, List<PortalViews.Root> roots) {
        if (roots.isEmpty() && !demand.containsKey(player)) {
            return List.of();
        }
        Set<PortalSection.Key> wanted = new LinkedHashSet<>();
        List<PortalViews.Root> active = new ArrayList<>();
        Vec3 eye = player.getEyePosition();
        Vec3 looking = player.getLookAngle();
        var server = player.serverLevel().getServer();
        for (PortalViews.Root root : roots) {
            var source = root.source().opening();
            Vec3 toward = Vec3.atCenterOf(source.origin()).subtract(eye);
            double slack = Math.max(source.width(), source.height());
            if (toward.dot(looking) < -slack) {
                continue;
            }
            var target = root.target().opening();
            ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, target.dimension()));
            if (level == null) {
                continue;
            }
            var center = SectionPos.of(target.origin());
            addViewSections(wanted, level, center);
            active.add(root);
            if (wanted.size() >= SECTIONS_PER_OBSERVER) {
                break;
            }
        }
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
        if (wanted.isEmpty()) {
            demand.remove(player);
        } else {
            demand.put(player, wanted);
        }
        return active;
    }

    private static void addViewSections(Set<PortalSection.Key> out, ServerLevel level, SectionPos center) {
        int lowest = Math.max(level.getMinSection(), center.y() - 1);
        int highest = Math.min(level.getMaxSection() - 1, center.y() + 1);
        for (int dy = lowest; dy <= highest; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (out.size() == SECTIONS_PER_OBSERVER) {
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
        for (int i = 0; i < remaining; i++) {
            var iterator = watches.entrySet().iterator();
            var entry = iterator.next();
            var key = entry.getKey();
            var watch = entry.getValue();
            iterator.remove();
            watches.put(key, watch);
            var position = SectionPos.of(key.section());
            ServerLevel level = watch.lease.level();
            var chunk = level.getChunkSource().getChunkNow(position.x(), position.z());
            if (chunk == null) {
                continue;
            }
            var brick = PortalSection.capture(level, chunk, position);
            if (watch.section == null || !watch.section.brick().equals(brick)) {
                watch.section = new PortalSection(key, ++revision, brick);
                for (ServerPlayer player : watch.observers) {
                    send(player, watch.section);
                }
            }
        }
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
        }
    }

    private void detach(ServerPlayer player, PortalSection.Key key) {
        Watch watch = watches.get(key);
        watch.observers.remove(player);
        if (watch.observers.isEmpty()) {
            watches.remove(key);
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

        private Watch(Lease lease) {
            this.lease = lease;
        }
    }
}
