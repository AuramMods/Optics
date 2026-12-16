package art.arcane.portalforge;

import art.arcane.optics.math.Vec3d;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.portalforge.api.PortalEdge;
import art.arcane.portalforge.api.PortalBlueprint;
import art.arcane.portalforge.api.AuthoredPortal;
import art.arcane.portalforge.api.PortalRenderStyle;
import art.arcane.portalforge.api.PortalStyleState;
import art.arcane.portalforge.api.PortalInstability;
import art.arcane.portalforge.api.PortalStyleEvent;
import art.arcane.portalforge.api.PortalEndpointInfo;
import art.arcane.portalforge.api.PortalEvent;
import art.arcane.portalforge.api.PortalMotion;
import art.arcane.portalforge.api.PortalOpening;
import art.arcane.portalforge.api.PortalPairInfo;
import art.arcane.portalforge.api.PortalPlacement;
import art.arcane.portalforge.api.PortalService;
import art.arcane.portalforge.api.PortalHostFace;
import art.arcane.portalforge.api.PortalShape;
import art.arcane.portalforge.api.PortalVolume;
import art.arcane.portalforge.api.PortalVolumeEvent;
import art.arcane.portalforge.api.PortalVolumeInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Implements the public API over the saved store. Internal: use {@code OpticsPortalsApi.portals(server)}. */
public final class PortalServiceImpl implements PortalService {
    private final MinecraftServer server;

    private PortalServiceImpl(MinecraftServer server) {
        this.server = server;
    }

    public static PortalService of(MinecraftServer server) {
        return new PortalServiceImpl(server);
    }

    private PortalStore store() {
        return PortalStore.get(server);
    }

    @Override
    public AuthoredPortal createAuthored(String name, AuthoredPortal.Kind kind, PortalBlueprint blueprint, boolean traversal, PortalEdge edge) {
        var cells = blueprint.markers();
        var level = server.getLevel(cells.dimension());
        if (level == null) throw new IllegalArgumentException("Unknown selection dimension.");
        var ship = art.arcane.portalforge.api.PortalShips.containing(level, cells.origin());
        art.arcane.portalforge.api.PortalMount mount = null;
        if (ship != null) {
            mount = ShipAnchors.support(level, blueprint, ship);
            blueprint = ShipAnchors.local(blueprint, ship);
        } else if (art.arcane.portalforge.api.PortalShips.inStorage(level, cells.origin())
            || !level.isInWorldBounds(cells.origin()) || !level.isInWorldBounds(cells.farCorner())
            || !level.getWorldBorder().isWithinBounds(cells.origin()) || !level.getWorldBorder().isWithinBounds(cells.farCorner()))
            throw new IllegalArgumentException("The selection is outside the world.");
        var portal = new AuthoredPortal(UUID.randomUUID(), name, kind, blueprint, traversal, edge, null, null, 1, art.arcane.portalforge.api.WorkshopPose.atMarkers(blueprint), mount);
        store().putAuthored(portal);
        MinecraftForge.EVENT_BUS.post(new art.arcane.portalforge.api.WorkshopPortalEvent.Created(server,portal));
        return portal;
    }

    @Override
    public Optional<AuthoredPortal> findAuthored(UUID id) { return Optional.ofNullable(store().authored(id)); }

    @Override
    public List<AuthoredPortal> authored() { return store().authored(); }

    private AuthoredPortal authored(UUID id, long revision) {
        var p = findAuthored(id).orElseThrow(() -> new IllegalArgumentException("That portal was removed."));
        if (p.revision() != revision) throw new IllegalArgumentException("The portal changed. Reopen it to edit the current settings.");
        return p;
    }

    @Override
    public AuthoredPortal editAuthored(UUID id, long revision, String name, boolean traversal, PortalEdge edge) {
        var before = authored(id, revision);
        var next = before.edit(name, traversal, edge);
        if (before.name().equals(next.name()) && before.traversal() == traversal && before.edge().equals(edge)) return before;
        store().putAuthored(next);
        MinecraftForge.EVENT_BUS.post(new art.arcane.portalforge.api.WorkshopPortalEvent.Changed(server,next));
        return next;
    }

    @Override
    public AuthoredPortal flipAuthored(UUID id, long revision) {
        var next = authored(id, revision).flipped();
        store().putAuthored(next);
        OpticsPortals.workshop().carry.updateFront(server, next);
        MinecraftForge.EVENT_BUS.post(new art.arcane.portalforge.api.WorkshopPortalEvent.Changed(server,next));
        return next;
    }

    @Override
    public void linkAuthored(UUID id, long revision, UUID other, long otherRevision) {
        var a = authored(id, revision);
        var b = other == null ? null : authored(other, otherRevision);
        if (id.equals(other) || a.kind() != AuthoredPortal.Kind.PORTAL || b != null && b.kind() != AuthoredPortal.Kind.PORTAL)
            throw new IllegalArgumentException("Choose two distinct Portal ends.");
        if (java.util.Objects.equals(a.peer(), other)) return;
        var changed = new java.util.ArrayList<AuthoredPortal>();
        detachPeer(a,changed);
        if (b != null) {
            detachPeer(b,changed);
            changed.add(b.withPeer(id));
        }
        changed.add(a.withPeer(other));
        changed.forEach(store()::putAuthored);
        for (var next : changed) MinecraftForge.EVENT_BUS.post(new art.arcane.portalforge.api.WorkshopPortalEvent.Changed(server,next));
    }

    private void detachPeer(AuthoredPortal portal,List<AuthoredPortal> changed) {
        if (portal.peer() == null) return;
        var previous = store().authored(portal.peer());
        if (previous != null && portal.id().equals(previous.peer())) changed.add(previous.withPeer(null));
    }

    @Override
    public void pickUpAuthored(ServerPlayer builder, UUID id) {
        if (builder.server != server || !builder.isHolding(OpticsPortals.WAND.get()) || !PortalAuthoring.mayEdit(builder.createCommandSourceStack()))
            throw new IllegalArgumentException("Creative or operator access and a Portal Wand are required.");
        var portal = findAuthored(id).orElseThrow(() -> new IllegalArgumentException("Portal removed."));
        if (!portal.pose().dimension().equals(builder.level().dimension()))
            throw new IllegalArgumentException("Pick up the portal in its current dimension.");
        var live = ShipAnchors.sample(portal, ShipAnchors.server(server));
        if (live == null) throw new IllegalArgumentException("The ship is not loaded.");
        OpticsPortals.workshop().carry.pickUp(builder,live);
    }

    @Override public boolean placeHeld(ServerPlayer builder) {
        return builder.server == server && OpticsPortals.workshop().carry.place(builder);
    }

    @Override public Optional<UUID> heldPortal(ServerPlayer builder) {
        return builder.server == server ? OpticsPortals.workshop().carry.heldPortal(builder) : Optional.empty();
    }

    @Override
    public AuthoredPortal placeAuthored(UUID id, art.arcane.portalforge.api.WorkshopPose pose) {
        var p = findAuthored(id).orElseThrow(() -> new IllegalArgumentException("That portal was removed."));
        if (p.pose().equals(pose)) return p;
        var level = server.getLevel(pose.dimension());
        var pos = BlockPos.containing(pose.center());
        if (level == null || !level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos))
            throw new IllegalArgumentException("Portal center outside the world.");
        var next = p.mount() == null ? p.placed(pose) : p.anchored(pose, null);
        store().putAuthored(next);
        MinecraftForge.EVENT_BUS.post(new art.arcane.portalforge.api.WorkshopPortalEvent.Changed(server,next));
        return next;
    }

    @Override
    public AuthoredPortal aimCamera(UUID viewer, AuthoredPortal.Camera camera) {
        var before = findAuthored(viewer).orElseThrow(() -> new IllegalArgumentException("That viewer was removed."));
        if (before.kind() != AuthoredPortal.Kind.VIEWER) throw new IllegalArgumentException("Select a viewer.");
        if (java.util.Objects.equals(before.camera(), camera)) return before;
        var next = before.withCamera(camera);
        store().putAuthored(next);
        MinecraftForge.EVENT_BUS.post(new art.arcane.portalforge.api.WorkshopPortalEvent.Changed(server,next));
        return next;
    }

    private UUID styleTarget(UUID id) {
        if (id == null || (store().find(id) == null && store().volume(id) == null && store().authored(id) == null))
            throw new IllegalArgumentException("No portal with ID " + id);
        return id;
    }

    @Override
    public PortalStyleState renderStyle(UUID id) {
        return store().styles.get(styleTarget(id));
    }

    @Override
    public PortalStyleState defaultRenderStyle() {
        return store().styles.get(null);
    }

    @Override
    public PortalStyleState setDefaultRenderStyle(PortalRenderStyle style) {
        return setStyle(null, java.util.Objects.requireNonNull(style));
    }

    @Override
    public PortalStyleState setRenderStyle(UUID id, PortalRenderStyle style) {
        return setStyle(styleTarget(id), java.util.Objects.requireNonNull(style));
    }

    @Override
    public PortalStyleState resetRenderStyle(UUID id) {
        return setStyle(styleTarget(id), null);
    }

    @Override
    public void setPairRenderStyle(UUID endpoint, PortalRenderStyle style) {
        var pair = require(endpoint);
        setRenderStyle(pair.first().id(), style);
        if (pair.second() != null) setRenderStyle(pair.second().id(), style);
    }

    @Override
    public PortalStyleState setInstability(UUID id, PortalInstability signal) {
        return updateSignal(styleTarget(id), java.util.Objects.requireNonNull(signal));
    }

    @Override
    public PortalStyleState clearInstability(UUID id) {
        return updateSignal(styleTarget(id), null);
    }

    private PortalStyleState updateSignal(UUID id, PortalInstability value) {
        var styles = store().styles;
        var before = styles.get(id);
        if (!styles.signal(id, value)) return before;
        return styleChanged(id, before);
    }

    private PortalStyleState setStyle(UUID id, PortalRenderStyle style) {
        var styles = store().styles;
        var before = styles.get(id);
        if (!styles.set(id, style)) return before;
        return styleChanged(id, before);
    }

    private PortalStyleState styleChanged(UUID id, PortalStyleState before) {
        var store = store();
        var after = store.styles.get(id);
        store.setDirty();
        MinecraftForge.EVENT_BUS.post(new PortalStyleEvent(server, Optional.ofNullable(id), before, after));
        return after;
    }

    @Override
    public PortalPairInfo link(PortalOpening first, PortalOpening second, PortalShape shape, PortalEdge edge) {
        var pair = store().create(server, opening(first), opening(second), appearance(shape, edge));
        return created(pair);
    }

    @Override
    public PortalPairInfo mirror(PortalOpening opening, PortalShape shape, PortalEdge edge) {
        var pair = store().createMirror(server, opening(opening), appearance(shape, edge));
        return created(pair);
    }

    private PortalPairInfo created(PortalPair pair) {
        var info = info(pair);
        MinecraftForge.EVENT_BUS.post(new PortalEvent.Created(server, info));
        return info;
    }

    @Override
    public Optional<PortalPairInfo> find(UUID endpoint) {
        var pair = endpoint == null ? null : store().find(endpoint);
        return pair == null ? Optional.empty() : Optional.of(info(pair));
    }

    @Override
    public List<PortalPairInfo> all() {
        return store().pairs().stream().map(PortalServiceImpl::info).toList();
    }

    @Override
    public List<PortalPairInfo> near(ResourceKey<Level> dimension, Vec3 point, double radius) {
        double squared = radius * radius;
        return store().pairs().stream().filter(pair -> near(pair.first(), dimension, point, squared)
            || pair.second() != null && near(pair.second(), dimension, point, squared)).map(PortalServiceImpl::info).toList();
    }

    private boolean near(PortalPair.End end, ResourceKey<Level> dimension, Vec3 point, double squared) {
        if (!end.opening().dimension().equals(dimension.location())) return false;
        var live = ShipAnchors.sample(end, ShipAnchors.server(server));
        if (live == null) return false;
        var center = PortalPose.of(live, PortalStore.time(server)).center;
        return point.distanceToSqr(center.x, center.y, center.z) <= squared;
    }

    @Override
    public Optional<UUID> aimedAt(ServerPlayer player) {
        return Optional.ofNullable(aimed(player));
    }

    static UUID aimed(ServerPlayer player) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(player.getBlockReach()));
        var level = player.serverLevel();
        Vec3 hit = art.arcane.portalforge.api.PortalShips.hitPoint(level,
            level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player)), 1);
        var server = level.getServer();
        var crossing = PortalStore.get(server).firstCrossing(player, PortalStore.time(server),
            new Vec3d(eye.x, eye.y, eye.z), new Vec3d(hit.x, hit.y, hit.z), null, null, true);
        var object = PortalWorkshop.firstHit(player, PortalStore.get(server), eye, hit,
            crossing == null ? Double.POSITIVE_INFINITY : crossing.crossing().fraction());
        return object != null ? object.id() : crossing == null ? null : crossing.endpoint().id();
    }

    @Override
    public boolean remove(UUID endpoint) {
        var authored = store().authored(endpoint);
        if (authored != null && store().removeAuthored(endpoint)) {
            var formerPeer = authored.peer() == null ? null : store().authored(authored.peer());
            if (formerPeer != null) MinecraftForge.EVENT_BUS.post(new art.arcane.portalforge.api.WorkshopPortalEvent.Changed(server,formerPeer));
            MinecraftForge.EVENT_BUS.post(new art.arcane.portalforge.api.WorkshopPortalEvent.Removed(server,authored));
            return true;
        }
        var volume = store().volume(endpoint);
        if (volume != null) {
            store().removeVolume(volume.id());
            MinecraftForge.EVENT_BUS.post(new PortalVolumeEvent.Removed(server, volume.info()));
            return true;
        }
        var pair = endpoint == null ? null : store().find(endpoint);
        if (pair == null) return false;
        store().remove(pair);
        MinecraftForge.EVENT_BUS.post(new PortalEvent.Removed(server, info(pair)));
        return true;
    }

    @Override
    public PortalPairInfo setShape(UUID endpoint, PortalShape shape) {
        var pair = require(endpoint);
        var previous = pair.appearance();
        return change(pair, () -> {
            store().setAppearance(pair, new PortalAppearance(descriptor(shape), previous.amplitude(), previous.speed()));
            return store().find(endpoint);
        });
    }

    @Override
    public PortalPairInfo setEdge(UUID endpoint, PortalEdge edge) {
        var pair = require(endpoint);
        return change(pair, () -> {
            store().setAppearance(pair, new PortalAppearance(pair.appearance().shape(), edge.amplitude(), edge.speed()));
            return store().find(endpoint);
        });
    }

    @Override
    public PortalPairInfo move(UUID endpoint, PortalOpening opening, PortalPlacement placement) {
        var pair = require(endpoint);
        return change(pair, () -> store().move(server, pair, endpoint, opening(opening), PortalMotion.hold(placement)));
    }

    @Override
    public PortalPairInfo attachFace(UUID endpoint, ResourceKey<Level> dimension, BlockPos position, net.minecraft.core.Direction face) {
        var pair = require(endpoint);
        var level = server.getLevel(dimension);
        if (level == null) throw new IllegalArgumentException("Unknown host dimension.");
        var state = level.getBlockState(position);
        if (state.isAir()) throw new IllegalArgumentException("Choose a block to host the portal.");
        var block = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock());
        var ship = art.arcane.portalforge.api.PortalShips.containing(level, position);
        if (ship == null && art.arcane.portalforge.api.PortalShips.inStorage(level, position))
            throw new IllegalArgumentException("Choose a loaded ship.");
        var next = PortalPair.End.onFace(endpoint, dimension.location(), ship == null ? position : ship.local(position),
            new PortalHostFace(block, face)).mounted(ship == null ? null : ship.mount(position));
        return change(pair, () -> store().reanchor(server, pair, next));
    }

    @Override
    public PortalPairInfo setMotion(UUID endpoint, PortalMotion motion) {
        var pair = require(endpoint);
        return change(pair, () -> store().setMotion(pair, endpoint, motion));
    }

    @Override
    public PortalPlacement placement(UUID endpoint) {
        return require(endpoint).end(endpoint).motion().at(gameTime());
    }

    @Override
    public long gameTime() {
        return server.overworld().getGameTime();
    }

    @Override
    public PortalVolumeInfo volume(PortalVolume volume, ResourceKey<Level> targetDimension, BlockPos targetOrigin,
                                   Rotation rotation, boolean live) {
        var created = store().createVolume(server, new VolumePortal(UUID.randomUUID(), volume, targetDimension.location(),
            targetOrigin, rotation, live)).info();
        MinecraftForge.EVENT_BUS.post(new PortalVolumeEvent.Created(server, created));
        return created;
    }

    @Override
    public Optional<PortalVolumeInfo> findVolume(UUID volume) {
        return Optional.ofNullable(store().volume(volume)).map(VolumePortal::info);
    }

    @Override
    public List<PortalVolumeInfo> volumes() {
        return store().volumes().stream().map(VolumePortal::info).toList();
    }

    @Override
    public List<PortalVolumeInfo> volumesNear(ResourceKey<Level> dimension, Vec3 point, double radius) {
        return store().volumesNear(dimension.location(), point.x, point.y, point.z, radius).stream()
            .map(VolumePortal::info).toList();
    }

    @Override
    public PortalVolumeInfo reshape(UUID volume, PortalVolume cells) {
        var previous = requireVolume(volume);
        return changeVolume(previous, previous.withVolume(cells));
    }

    @Override
    public PortalVolumeInfo retarget(UUID volume, ResourceKey<Level> targetDimension, BlockPos targetOrigin, Rotation rotation) {
        var previous = requireVolume(volume);
        return changeVolume(previous, previous.withTarget(targetDimension.location(), targetOrigin, rotation));
    }

    @Override
    public PortalVolumeInfo setLive(UUID volume, boolean live) {
        var previous = requireVolume(volume);
        return changeVolume(previous, previous.withLive(live));
    }

    private VolumePortal requireVolume(UUID id) {
        var volume = store().volume(id);
        if (volume == null) throw new IllegalArgumentException("No volume portal " + id + ".");
        return volume;
    }

    private PortalVolumeInfo changeVolume(VolumePortal previous, VolumePortal next) {
        var saved = store().replaceVolume(server, next);
        if (!saved.equals(previous)) {
            MinecraftForge.EVENT_BUS.post(new PortalVolumeEvent.Changed(server, previous.info(), saved.info()));
        }
        return saved.info();
    }

    /** Re-reads live volumes whose boxes are loaded. Runs once a second on the server thread. */
    static void refreshLiveVolumes(MinecraftServer server) {
        var store = PortalStore.get(server);
        for (var volume : store.volumes()) {
            if (!volume.live()) continue;
            var level = server.getLevel(volume.volume().dimension());
            var box = volume.volume();
            if (level == null || !level.hasChunksAt(box.origin(), box.farCorner())) continue;
            PortalVolume captured;
            try {
                captured = PortalVolume.capture(level, box.origin(), box.farCorner());
            } catch (IllegalArgumentException tooComplex) {
                continue; // Keep the last surface that fit within the face limit.
            }
            if (!captured.equals(box)) {
                var next = store.replaceVolume(server, volume.withVolume(captured));
                MinecraftForge.EVENT_BUS.post(new PortalVolumeEvent.Changed(server, volume.info(), next.info()));
            }
        }
    }

    private PortalPair require(UUID endpoint) {
        var pair = endpoint == null ? null : store().find(endpoint);
        if (pair == null) throw new IllegalArgumentException("No portal endpoint " + endpoint + ".");
        return pair;
    }

    private PortalPairInfo change(PortalPair previous, java.util.function.Supplier<PortalPair> change) {
        var next = change.get();
        var before = info(previous);
        var after = info(next);
        if (!before.equals(after)) MinecraftForge.EVENT_BUS.post(new PortalEvent.Changed(server, before, after));
        return after;
    }

    static PortalPairInfo info(PortalPair pair) {
        var appearance = pair.appearance();
        return new PortalPairInfo(info(pair.first()), pair.second() == null ? null : info(pair.second()),
            PortalShape.parse(appearance.shape().format()), new PortalEdge(appearance.amplitude(), appearance.speed()));
    }

    static PortalEndpointInfo info(PortalPair.End end) {
        return new PortalEndpointInfo(end.id(), opening(end.opening()), end.motion(), end.host());
    }

    static PortalOpening opening(PortalPair.Opening opening) {
        return new PortalOpening(ResourceKey.create(Registries.DIMENSION, opening.dimension()), opening.origin(),
            opening.facing(), opening.width(), opening.height(), opening.mount());
    }

    static PortalPair.Opening opening(PortalOpening opening) {
        return new PortalPair.Opening(opening.dimension().location(), opening.origin(), opening.facing(),
            opening.width(), opening.height(), opening.mount());
    }

    static ShapeDescriptor descriptor(PortalShape shape) {
        return ShapeDescriptor.parse(shape.descriptor());
    }

    private static PortalAppearance appearance(PortalShape shape, PortalEdge edge) {
        return new PortalAppearance(descriptor(shape), edge.amplitude(), edge.speed());
    }
}
