package art.arcane.portalforge;

import art.arcane.optics.stream.Brick;
import com.mojang.logging.LogUtils;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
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
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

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
    private volatile Object registryEpoch = new Object();
    private Object sampledEpoch;
    private PortalSectionInput.Sampler sampler;
    private long nextDiagnostic;
    private boolean underPressure;

    void invalidateRegistry() {
        // ID mapping notifications may originate outside the server tick.
        registryEpoch = new Object();
    }

    void unload(ServerLevel level, LevelChunk chunk) {
        if (watches.isEmpty() || !leases.containsKey(new Lease(level, chunk.getPos()))) return;
        var pos = chunk.getPos();
        for (int y = level.getMinSection(); y < level.getMaxSection(); y++) {
            var key = new PortalSection.Key(level.dimension().location(), SectionPos.asLong(pos.x, y, pos.z));
            var watch = watches.get(key);
            if (watch != null && watch.chunk == chunk) watch.invalidate();
        }
    }

    void unload(ServerLevel level) {
        if (watches.isEmpty()) return;
        for (var it = demand.entrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            entry.getValue().removeIf(key -> {
                var watch = watches.get(key);
                if (watch.lease.level() != level) return false;
                detach(entry.getKey(), key);
                send(entry.getKey(), new Drop(key));
                return true;
            });
            if (entry.getValue().isEmpty()) it.remove();
        }
    }

    PortalSectionFeed(SimpleChannel channel) {
        this.channel = channel;
    }

    List<PortalViews.Root> update(ServerPlayer player, List<PortalViews.Root> roots, boolean nested,
                                  Map<PortalSection.Key, ServerLevel> hulls) {
        if (roots.isEmpty() && hulls.isEmpty() && !demand.containsKey(player)) {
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
        for (var root : active) {
            if (wanted.size() >= limit) break;
            var frame = root.target().frame();
            if (frame == null) continue;
            var block = root.destinationBlock(tick);
            var position = net.minecraft.world.phys.Vec3.atCenterOf(block);
            var velocity = frame.velocityAt(position);
            if (velocity.lengthSqr() < .01) continue;
            var ahead = position.add(velocity.scale(Math.min(16, 32 / velocity.length())));
            var dimension = root.target().opening().dimension();
            var level = destinations.get(new PortalSection.Key(dimension, SectionPos.asLong(block)));
            addViewSections(wanted, level, SectionPos.of(net.minecraft.core.BlockPos.containing(ahead)), limit);
        }
        wanted.addAll(hulls.keySet());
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
                var hull = hulls.get(key);
                ServerLevel level = hull != null ? hull : server.getLevel(ResourceKey.create(Registries.DIMENSION, key.dimension()));
                attach(player, key, level, hull != null);
                if (hull != null && watches.get(key).section == null) firstCenters.add(key);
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

    void tick(boolean underPressure) {
        this.underPressure = underPressure;
        Object epoch = registryEpoch;
        if (epoch != sampledEpoch) {
            watches.values().forEach(Watch::invalidate);
            closeSampler();
            sampledEpoch = epoch;
        }
        int remaining = Math.min(SECTION_BUDGET, watches.size());
        int first = Math.min(Math.min(remaining, SECTION_BUDGET / 2), firstCenters.size());
        for (int i = 0; i < first; i++) {
            var iterator = firstCenters.iterator();
            var key = iterator.next();
            iterator.remove();
            var watch = watches.remove(key);
            watches.put(key, watch);
            if (!capture(key, watch, true)) firstCenters.add(key);
        }
        for (int i = first; i < remaining; i++) {
            var iterator = watches.entrySet().iterator();
            var entry = iterator.next();
            var key = entry.getKey();
            var watch = entry.getValue();
            iterator.remove();
            watches.put(key, watch);
            if (capture(key, watch, firstCenters.contains(key))) firstCenters.remove(key);
        }
    }

    private boolean capture(PortalSection.Key key, Watch watch, boolean firstCenter) {
        var position = SectionPos.of(key.section());
        ServerLevel level = watch.lease.level();
        var chunk = level.getChunkSource().getChunkNow(position.x(), position.z());
        if (watch.chunk != chunk) {
            watch.invalidate();
            watch.chunk = chunk;
        }
        if (chunk == null) return false;
        if (sampler == null) sampler = new PortalSectionInput.Sampler();
        var current = sampler.sample(level, chunk, position, watch.input);
        if (watch.input != current) {
            watch.cancelJob();
            watch.input = current;
        }
        if (current != watch.applied) {
            Brick brick = packForVisit(level, watch, current, firstCenter);
            if (brick == null) return false;
            watch.job = null;
            watch.deferred = false;
            watch.applied = current;
            var next = PortalSection.refresh(watch.section, key, revision + 1, brick);
            if (watch.section != next) {
                watch.section = next;
                revision = next.revision();
                for (ServerPlayer player : watch.observers) send(player, watch.section);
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

    private Brick packForVisit(ServerLevel level, Watch watch, PortalSectionInput current, boolean firstCenter) {
        if (watch.applied != null && current.blocks() == watch.applied.blocks()) {
            return current.lit(watch.section.brick());
        }
        if (watch.job != null && watch.job.isDone()) {
            try {
                return watch.job.get(0, TimeUnit.NANOSECONDS);
            } catch (ExecutionException | CancellationException | TimeoutException failure) {
                warn(failure);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        boolean firstVisible = watch.section == null;
        if (!(firstVisible && firstCenter) && !watch.deferred && OpticsPortals.PACKING_WORKER.get()
                && PortalPackingWorker.available()) {
            try {
                watch.job = PortalPackingWorker.offer(level, firstVisible, underPressure, current);
                watch.deferred = true;
                return null;
            } catch (RuntimeException failure) {
                warn(failure);
            }
        }
        // A center is due now. Any other dirty watch can defer for just one ordinary visit.
        watch.cancelJob();
        return current.pack();
    }

    private void warn(Throwable failure) {
        long now = System.nanoTime();
        if (nextDiagnostic == 0 || now - nextDiagnostic >= 0) {
            LogUtils.getLogger().warn("Falling back to server-thread portal packing", failure);
            nextDiagnostic = now + TimeUnit.MINUTES.toNanos(1);
        }
    }

    private void closeSampler() {
        if (sampler != null) sampler.close();
        sampler = null;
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
        watches.values().forEach(Watch::invalidate);
        closeSampler();
        demand.clear();
        watches.clear();
        firstCenters.clear();
        leases.clear();
    }

    private void attach(ServerPlayer player, PortalSection.Key key, ServerLevel level, boolean hull) {
        Watch watch = watches.computeIfAbsent(key, ignored -> {
            Lease lease = new Lease(level, SectionPos.of(key.section()).chunk());
            if (!hull && leases.merge(lease, 1, Integer::sum) == 1) {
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
            watch.invalidate();
            watches.remove(key);
            firstCenters.remove(key);
            Lease lease = watch.lease;
            if (lease.level().dimension().location().equals(key.dimension()) && leases.compute(lease, (ignored, count) -> count == 1 ? null : count - 1) == null) {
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
        private LevelChunk chunk;
        private PortalSectionInput input;
        private PortalSectionInput applied;
        private Future<Brick> job;
        private boolean deferred;
        private Map<Integer, PortalKinetics.Motion> motion = Map.of();

        void cancelJob() {
            if (job != null) job.cancel(false);
            job = null;
        }

        void invalidate() {
            cancelJob();
            chunk = null;
            input = null;
            applied = null;
            deferred = false;
        }

        private Watch(Lease lease) {
            this.lease = lease;
        }
    }
}
