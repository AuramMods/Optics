package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalStyleState;
import art.arcane.portalforge.api.PortalShips;
import art.arcane.portalforge.api.PortalFrame;
import net.minecraftforge.event.TickEvent;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Mod.EventBusSubscriber(modid = OpticsPortals.ID, value = Dist.CLIENT)
public final class ClientPortalViews {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<PortalSection.Key, PortalSection> SECTIONS = new HashMap<>();
    private static final Map<PortalSection.Key, Map<Integer, PortalKinetics.Motion>> KINETICS = new HashMap<>();
    private static final Map<UUID, PortalEnvironments.Sample> ENVIRONMENTS = new HashMap<>();
    private static final Map<UUID, PortalAppearance> APPEARANCES = new HashMap<>();
    private static final Map<UUID, PortalStyleState> STYLES = new HashMap<>();
    private static long styleSequence;
    private static long captureGeneration;

    static long captureGeneration() { return captureGeneration; }
    private static PortalViews.Snapshot snapshot;
    private static PortalGraph.Snapshot graph;
    private record MeshTarget(ResourceLocation dimension,SectionPos section,PortalPair.End animated) {
        static MeshTarget of(PortalViews.Root root) {
            if (root.workshop()!=null && !root.mounted()) return new MeshTarget(root.target().opening().dimension(),
                SectionPos.of(root.destinationBlock(0)),null);
            return new MeshTarget(root.target().opening().dimension(),null,root.target());
        }
        SectionPos center() {
            if (animated == null) return section;
            var end = ShipAnchors.sample(animated, ClientPortalViews::frame);
            return end == null ? null : SectionPos.of(end.sceneBlock(animationTime()));
        }
    }
    private static Map<UUID, MeshTarget> targets = Map.of();
    private static Map<ResourceLocation, List<PortalViews.Root>> links = Map.of();
    private static Set<UUID> lastDemand = Set.of();
    private static long lastDemandRevision;
    private static long sectionGeneration;
    private static long linkage;
    private static final SectionChange[] changes = new SectionChange[512];
    private static final Map<UUID, SectionPos> movingCenters = new HashMap<>();

    record SectionChange(PortalSection.Key key, boolean dropped) {}

    static long linkage() { return linkage; }

    private static void changed(PortalSection.Key key, boolean dropped) {
        changes[(int) (++sectionGeneration % changes.length)] = new SectionChange(key, dropped);
    }

    static SectionChange changeAfter(long position) {
        if (position < 0 || sectionGeneration - position > changes.length) return null;
        return changes[(int) ((position + 1) % changes.length)];
    }

    static void trackMovement() {
        if (movingCenters.isEmpty()) return;
        for (var entry : movingCenters.entrySet()) {
            var center = targets.get(entry.getKey()).center();
            if (!java.util.Objects.equals(center, entry.setValue(center))) changed(null, false);
        }
    }

    private ClientPortalViews() {
    }

    static void replace(PortalViews.Snapshot next) {
        invalidateLinks(snapshot == null ? List.of() : snapshot.roots(), next.roots(), false);
        snapshot = next;
        rebuildTargets();
        LOGGER.debug("Received {} portal views in {}", next.roots().size(), next.dimension());
    }

    static void motion(WorkshopMotionFeed.Batch batch) {
        boolean nested = batch.graphRevision() != 0;
        if (nested ? graph == null || !graph.dimension().equals(batch.dimension()) :
            snapshot == null || !snapshot.dimension().equals(batch.dimension())) return;
        var previous = nested ? graph.links() : snapshot.roots();
        var byId = new HashMap<UUID,WorkshopMotionFeed.Change>();
        batch.changes().forEach(c -> byId.put(c.source(),c));
        var updated = previous.stream().map(r -> {
            var change = byId.get(r.source().id());
            if (change == null || r.workshop() == null) return r;
            var p = r.workshop().portal().placed(change.pose());
            if (!p.pose().dimension().equals(r.workshop().portal().pose().dimension())
                || !change.target().opening().dimension().equals(r.target().opening().dimension())
                || p.pose().center().distanceToSqr(r.workshop().portal().pose().center()) > 64
                || r.target().opening().origin().distSqr(change.target().opening().origin()) > 64)
                PortalFrameCache.invalidateSource(p.id());
            WorkshopCarryClient.sample(r,p,change.target());
            return WorkshopView.root(p,WorkshopView.endpoint(p),change.target());
        }).toList();
        if (nested) setGraph(new PortalGraph.Snapshot(batch.graphRevision(),batch.dimension(),updated));
        else snapshot = new PortalViews.Snapshot(batch.dimension(),updated);
        rebuildTargets();
    }

    static void placed(WorkshopCarry.Grip grip,art.arcane.portalforge.api.WorkshopPose pose) {
        java.util.function.UnaryOperator<PortalViews.Root> apply = root -> {
            if (root.workshop() == null) return root;
            var p = root.workshop().portal();
            boolean source = grip.portal().equals(p.id());
            boolean target = grip.portal().equals(root.target().id());
            if (!source && !target) return root;
            if (source) p = p.placed(pose);
            return WorkshopView.root(p,WorkshopView.endpoint(p),target
                ? WorkshopCarryClient.endpointAt(root.target(),grip,pose) : root.target());
        };
        if (snapshot != null) snapshot = new PortalViews.Snapshot(snapshot.dimension(),snapshot.roots().stream().map(apply).toList());
        if (graph != null) setGraph(new PortalGraph.Snapshot(graph.revision(),graph.dimension(),graph.links().stream().map(apply).toList()));
        rebuildTargets();
    }

    static void replaceGraph(PortalGraph.Snapshot next) {
        invalidateLinks(graph == null ? List.of() : graph.links(), next.links(), true);
        setGraph(next);
        rebuildTargets();
    }

    private static void setGraph(PortalGraph.Snapshot next) {
        graph = next;
        links = next.links().stream().collect(Collectors.groupingBy(link -> link.source().opening().dimension()));
    }

    private static void invalidateLinks(List<PortalViews.Root> previous, List<PortalViews.Root> next, boolean graphLinks) {
        if (previous.equals(next)) return;
        var removed = new java.util.HashSet<>(previous);
        removed.removeAll(next);
        for (var link : removed) PortalFrameCache.invalidateSource(link.source().id());
        if (graphLinks) {
            var added = new java.util.HashSet<>(next);
            added.removeAll(previous);
            for (var link : added) {
                var opening = link.source().opening();
                PortalFrameCache.invalidateViews(view -> view.target().opening().dimension().equals(opening.dimension())
                    && PortalViews.nearExit(view.target().opening(), opening));
            }
        }
    }

    private static void rebuildTargets() {
        var known = new LinkedHashMap<UUID, MeshTarget>();
        if (snapshot != null) {
            snapshot.roots().forEach(root -> known.put(root.target().id(), MeshTarget.of(root)));
            if (graph != null && graph.dimension().equals(snapshot.dimension())) {
                graph.links().forEach(link -> known.put(link.target().id(), MeshTarget.of(link)));
            }
        }
        var ids = new java.util.HashSet<>(known.keySet());
        if (snapshot != null) snapshot.roots().forEach(r -> ids.add(r.source().id()));
        if (graph != null) graph.links().forEach(r -> ids.add(r.source().id()));
        WorkshopCarryClient.retain(ids);
        if (!known.equals(targets)) {
            targets = known;
            linkage++;
            movingCenters.clear();
            known.forEach((id, target) -> {
                var end = target.animated();
                if (end != null && (end.opening().mount() != null || !end.motion().isRest())) movingCenters.put(id, target.center());
            });
            ENVIRONMENTS.entrySet().removeIf(entry -> {
                var target = targets.get(entry.getKey());
                return target == null || !target.dimension().toString().equals(entry.getValue().state().world().dimensionKey());
            });
            changed(null, false);
        }
    }

    /** Game time with the partial tick. Endpoint motions are evaluated at this time on the client. */
    static double animationTime() {
        var game = Minecraft.getInstance();
        return game.level == null ? 0 : game.level.getGameTime() + (double) game.getFrameTime();
    }

    static List<PortalViews.Root> roots(ResourceLocation dimension) {
        return snapshot != null && snapshot.dimension().equals(dimension) ? sampled(snapshot.roots()) : List.of();
    }

    static List<PortalViews.Root> links(ResourceLocation dimension) {
        return graph == null || snapshot == null || !graph.dimension().equals(snapshot.dimension())
            ? List.of() : sampled(links.getOrDefault(dimension, List.of()));
    }

    @SubscribeEvent
    public static void beginFrame(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            PortalShips.beginRenderFrame();
            ClientShips.begin();
        }
    }

    static PortalFrame frame(ResourceLocation dimension, UUID id) {
        var game = Minecraft.getInstance();
        if (game.level == null) return null;
        if (!game.level.dimension().location().equals(dimension)) {
            var hull = ClientShips.hull(ShipTracking.mesh(id), dimension);
            return hull == null ? null : hull.frame();
        }
        return PortalShips.render(game.level, id, game.getFrameTime());
    }

    private static List<PortalViews.Root> sampled(List<PortalViews.Root> roots) {
        if (roots.stream().noneMatch(PortalViews.Root::mounted)) return roots;
        return roots.stream().map(root -> ShipAnchors.sample(root, ClientPortalViews::frame))
            .filter(java.util.Objects::nonNull).toList();
    }

    static PortalAppearance appearance(PortalViews.Root root) {
        if (root.workshop() != null) {
            var edge = root.workshop().portal().edge();
            return new PortalAppearance(art.arcane.optics.shape.ShapeDescriptor.FULL, edge.amplitude(), edge.speed());
        }
        var appearance = APPEARANCES.get(root.source().id());
        return appearance != null ? appearance : PortalAppearance.defaults(root.wispy());
    }

    static PortalStyleState style(UUID id) {
        return STYLES.getOrDefault(id, PortalStyleFeed.DEFAULT);
    }

    static void confirmStyle(UUID id, PortalStyleState state) {
        var previous = style(id);
        if (state.equals(PortalStyleFeed.DEFAULT)) STYLES.remove(id);
        else STYLES.put(id, state);
        if (!previous.style().equals(state.style())) PortalFrameCache.invalidateSource(id);
    }

    static void applyStyles(PortalStyleFeed.Batch batch) {
        if (batch.sequence() <= styleSequence) return;
        styleSequence = batch.sequence();
        if (batch.reset()) {
            for (var id : STYLES.keySet()) PortalFrameCache.invalidateSource(id);
            STYLES.clear();
        }
        for (var delta : batch.changes()) {
            confirmStyle(delta.id(), delta.flags() == 0 ? PortalStyleFeed.DEFAULT : delta.apply(style(delta.id())));
        }
    }

    static void updateAppearance(UUID source, PortalAppearance appearance) {
        if (!java.util.Objects.equals(appearance, APPEARANCES.get(source))) PortalFrameCache.invalidateSource(source);
        if (appearance == null) APPEARANCES.remove(source);
        else APPEARANCES.put(source, appearance);
    }

    private static final Map<UUID,Integer> recentCameraRoots = new HashMap<>();
    private static List<UUID> reportedRoots = List.of();
    private static int checkedTick = Integer.MIN_VALUE;
    private static long lastReportNanos;
    private static ResourceLocation reportedLevel;

    static void cameraDemand(ResourceLocation dimension, Set<UUID> visible) {
        var game = Minecraft.getInstance();
        if (game.player == null || game.getConnection() == null ||
            !PortalCameraDemand.CHANNEL.isRemotePresent(game.getConnection().getConnection())) return;
        int tick = game.player.tickCount;
        boolean changedLevel = !dimension.equals(reportedLevel);
        if (changedLevel) recentCameraRoots.clear();
        if (!changedLevel && tick == checkedTick) return;
        checkedTick = tick;
        visible.forEach(id -> recentCameraRoots.put(id,tick));
        recentCameraRoots.entrySet().removeIf(e -> tick-e.getValue()>30 || tick<e.getValue());
        var wanted = new java.util.LinkedHashSet<>(visible);
        for (var root : roots(dimension)) {
            if (recentCameraRoots.containsKey(root.source().id())) wanted.add(root.source().id());
        }
        var ordered = List.copyOf(wanted);
        long now = System.nanoTime();
        if (!changedLevel && ordered.equals(reportedRoots) && (wanted.isEmpty() || now - lastReportNanos < 1_000_000_000L)) return;
        PortalCameraDemand.CHANNEL.sendToServer(new PortalCameraDemand.Report(dimension,ordered));
        reportedLevel=dimension;
        reportedRoots=ordered;
        lastReportNanos = now;
    }

    static void demand(Set<UUID> sources) {
        if (sources.isEmpty() && lastDemand.isEmpty()) return;
        if (graph != null && (graph.revision() != lastDemandRevision || !lastDemand.equals(sources))) {
            lastDemand = Set.copyOf(sources);
            lastDemandRevision = graph.revision();
            PortalGraph.request(lastDemandRevision, lastDemand);
        }
    }

    static long sectionGeneration() {
        return sectionGeneration;
    }

    static Set<PortalSection.Key> sectionKeys() {
        return SECTIONS.keySet();
    }

    static PortalSection section(PortalSection.Key key) {
        return SECTIONS.get(key);
    }

    static Map<Integer, PortalKinetics.Motion> kinetics(PortalSection.Key key) {
        return KINETICS.getOrDefault(key, Map.of());
    }

    static void updateKinetics(PortalKinetics.Frame frame) {
        if (frame.motion().isEmpty()) KINETICS.remove(frame.key());
        else if (SECTIONS.containsKey(frame.key())) KINETICS.put(frame.key(), frame.motion());
    }

    static PortalEnvironments.Sample environment(UUID target) {
        return ENVIRONMENTS.get(target);
    }

    static void updateEnvironment(PortalEnvironments.Sample sample) {
        var target = targets.get(sample.target());
        if (target == null || !target.dimension().toString().equals(sample.state().world().dimensionKey())) {
            return;
        }
        var previous = ENVIRONMENTS.get(sample.target());
        var state = sample.state();
        if (previous == null || previous.state().gameTime() < state.gameTime()) {
            ENVIRONMENTS.put(sample.target(), sample);
            if (previous == null || !MeshEnvironment.from(sample).equals(MeshEnvironment.from(previous))) {
                changed(null, false);
            }
            LOGGER.debug("Portal environment {} dimension={} biome={} time={} skylight={} rain={}", sample.target(),
                state.world().dimensionKey(), state.world().biomeKey(), state.world().clockTime(),
                state.dimension().hasSkyLight(), state.sky().rain());
        }
    }

    static MeshEnvironment meshEnvironment(PortalSection.Key key) {
        var section = SectionPos.of(key.section());
        PortalEnvironments.Sample nearest = null;
        int distance = Integer.MAX_VALUE;
        for (var entry : targets.entrySet()) {
            var end = entry.getValue();
            var sample = ENVIRONMENTS.get(entry.getKey());
            if (sample == null || !end.dimension().equals(key.dimension())) {
                continue;
            }
            var center = end.center();
            if (center == null) continue;
            int dx = Math.abs(section.x() - center.x());
            int dy = Math.abs(section.y() - center.y());
            int dz = Math.abs(section.z() - center.z());
            if (Math.max(dx, Math.max(dy, dz)) > 1 || dx + dy + dz >= distance) {
                continue;
            }
            nearest = sample;
            distance = dx + dy + dz;
        }
        return nearest == null ? null : MeshEnvironment.from(nearest);
    }

    record MeshEnvironment(ResourceLocation biome, int minY, int height) {
        static MeshEnvironment from(PortalEnvironments.Sample sample) {
            var state = sample.state();
            return new MeshEnvironment(ResourceLocation.tryParse(state.world().biomeKey()),
                state.dimension().minY(), state.dimension().height());
        }
    }

    static void update(PortalSection next) {
        PortalSection previous = SECTIONS.get(next.key());
        if (previous == null || next.revision() > previous.revision()) {
            SECTIONS.put(next.key(), next);
            PortalLoadTrace.add(PortalLoadTrace.Field.arrivals, 1);
            changed(next.key(), false);
            LOGGER.debug("Received portal section {} revision {}", next.key(), next.revision());
        }
    }

    static void drop(PortalSection.Key key) {
        KINETICS.remove(key);
        if (SECTIONS.remove(key) != null) {
            // All resident near sections in this dimension may contribute geometry to a distant view.
            PortalFrameCache.invalidateViews(view -> view.target().opening().dimension().equals(key.dimension()));
            changed(key, true);
            LOGGER.debug("Released portal section {}", key);
        }
    }

    @SubscribeEvent
    public static void onDisconnect(ClientPlayerNetworkEvent.LoggingOut event) {
        WorkshopCarryClient.clear();
        reset();
    }

    @SubscribeEvent
    public static void onPlayerReplaced(ClientPlayerNetworkEvent.Clone event) {
        reset();
    }

    private static void reset() {
        ClientShips.clear();
        PortalShips.beginRenderFrame();
        recentCameraRoots.clear(); reportedLevel=null; reportedRoots=List.of(); checkedTick=Integer.MIN_VALUE;
        captureGeneration++;
        snapshot = null;
        ClientPortalActors.reset();
        ClientPortalLiving.reset();
        graph = null;
        targets = Map.of();
        movingCenters.clear();
        linkage++;
        java.util.Arrays.fill(changes, null);
        links = Map.of();
        lastDemand = Set.of();
        lastDemandRevision = 0;
        SECTIONS.clear();
        KINETICS.clear();
        ENVIRONMENTS.clear();
        APPEARANCES.clear();
        STYLES.clear();
        styleSequence = 0;
        changed(null, false);
    }
}
