package art.arcane.portalforge;

import art.arcane.optics.math.Box;
import art.arcane.optics.portal.PortalDefinition;
import art.arcane.portalforge.api.AuthoredPortal;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

// Only the server decides which openings to announce. The client can build view paths from this
// geometry without making arbitrary requests for world positions.
final class PortalViews {
    private static final String VERSION = "2";
    static final int MAX_ROOTS = 64;
    private static final double DISCOVERY_RANGE = 96.0;

    private final Map<ServerPlayer, Snapshot> sent = new IdentityHashMap<>();
    private final SimpleChannel channel = NetworkRegistry.ChannelBuilder
        .named(ResourceLocation.tryParse(OpticsPortals.ID + ":views"))
        .networkProtocolVersion(() -> VERSION)
        .clientAcceptedVersions(NetworkRegistry.acceptMissingOr(VERSION))
        .serverAcceptedVersions(VERSION::equals)
        .simpleChannel();
    // Keep the original channel and byte layout for clients that only know block-aligned pairs.
    private static final SimpleChannel POSED_VIEWS = NetworkRegistry.ChannelBuilder
        .named(ResourceLocation.tryParse(OpticsPortals.ID + ":posed_views"))
        .networkProtocolVersion(() -> "1")
        .clientAcceptedVersions(NetworkRegistry.acceptMissingOr("1"))
        .serverAcceptedVersions(NetworkRegistry.acceptMissingOr("1"))
        .simpleChannel();
    static final SimpleChannel HOST_VIEWS = NetworkRegistry.ChannelBuilder
        .named(ResourceLocation.tryParse(OpticsPortals.ID + ":host_views"))
        .networkProtocolVersion(() -> "1")
        .clientAcceptedVersions(NetworkRegistry.acceptMissingOr("1"))
        .serverAcceptedVersions(NetworkRegistry.acceptMissingOr("1"))
        .simpleChannel();

    static final SimpleChannel WORKSHOP_VIEWS = NetworkRegistry.ChannelBuilder
        .named(ResourceLocation.tryParse(OpticsPortals.ID + ":workshop_views"))
        .networkProtocolVersion(() -> "1").clientAcceptedVersions(NetworkRegistry.acceptMissingOr("1"))
        .serverAcceptedVersions(NetworkRegistry.acceptMissingOr("1")).simpleChannel();

    static final SimpleChannel SHIP_VIEWS = NetworkRegistry.ChannelBuilder
        .named(ResourceLocation.tryParse(OpticsPortals.ID + ":ship_views"))
        .networkProtocolVersion(() -> "1").clientAcceptedVersions(NetworkRegistry.acceptMissingOr("1"))
        .serverAcceptedVersions(NetworkRegistry.acceptMissingOr("1")).simpleChannel();

    enum Format {
        LEGACY, POSED, HOST, WORKSHOP, SHIP;
        boolean posed() { return this != LEGACY; }
        boolean workshop() { return this == WORKSHOP || this == SHIP; }

        boolean accepts(Root root) {
            if (root.mounted() && this != SHIP) return false;
            if (root.workshop() != null) return workshop();
            if (root.source().host() != null) return this == HOST || workshop();
            // A remote camera for an attached face does not create a return opening.
            if (root.target().host() != null) return false;
            return posed() || root.legacy();
        }
    }
    private final PortalSectionFeed sections = new PortalSectionFeed(channel);
    private final PortalEnvironments environments = new PortalEnvironments();
    private final PortalGraph graph = new PortalGraph(POSED_VIEWS);
    private final PortalStyleFeed styles = new PortalStyleFeed();
    private final PortalAppearanceFeed appearances = new PortalAppearanceFeed();
    private final PortalCameraDemand cameraDemand = new PortalCameraDemand();
    private final PortalSceneDemand sceneDemand = new PortalSceneDemand();
    private final PortalLivingFeed living = new PortalLivingFeed();
    private final PortalContraptions contraptions = new PortalContraptions();

    PortalViews() {
        WorkshopMotionFeed.register();
        registerViews(channel, Format.LEGACY);
        registerViews(POSED_VIEWS, Format.POSED);
        registerViews(HOST_VIEWS, Format.HOST);
        registerViews(WORKSHOP_VIEWS, Format.WORKSHOP);
        registerViews(SHIP_VIEWS, Format.SHIP);
        ShipTracking.register();
        channel.messageBuilder(PortalSection.class, 1, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(PortalSection::write)
            .decoder(PortalSection::read)
            .consumerMainThread((section, context) -> {
                ClientPortalViews.update(section);
                context.get().setPacketHandled(true);
            }).add();
        channel.messageBuilder(PortalSectionFeed.Drop.class, 2, NetworkDirection.PLAY_TO_CLIENT)
            .encoder((drop, buffer) -> drop.key().write(buffer))
            .decoder(buffer -> new PortalSectionFeed.Drop(PortalSection.Key.read(buffer)))
            .consumerMainThread((drop, context) -> {
                ClientPortalViews.drop(drop.key());
                context.get().setPacketHandled(true);
            }).add();
    }

    private void registerViews(SimpleChannel destination, Format format) {
        destination.messageBuilder(Snapshot.class, 0, NetworkDirection.PLAY_TO_CLIENT)
            .encoder((snapshot, buf) -> snapshot.write(buf, format))
            .decoder(buf -> Snapshot.read(buf, format))
            .consumerMainThread((snapshot, context) -> {
                ClientPortalViews.replace(snapshot);
                context.get().setPacketHandled(true);
            }).add();
    }

    static boolean supportsPoses(ServerPlayer player) {
        // Forge automation players have a packet listener but no Netty channel.
        var connection = player.connection.connection;
        return connection.channel() != null && POSED_VIEWS.isRemotePresent(connection);
    }

    static boolean supportsShips(ServerPlayer player) {
        var connection = player.connection.connection;
        return connection.channel() != null && SHIP_VIEWS.isRemotePresent(connection);
    }

    void refresh(ServerPlayer player) {
        if (!channel.isRemotePresent(player.connection.connection)) {
            return;
        }
        ResourceLocation dimension = player.serverLevel().dimension().location();
        PortalStore store = PortalStore.get(player.serverLevel().getServer());
        var eye = player.getEyePosition();
        boolean workshop = WORKSHOP_VIEWS.isRemotePresent(player.connection.connection);
        var frames = ShipAnchors.server(player.server);
        var roots = new ArrayList<>(nearby(store, dimension, eye, MAX_ROOTS, workshop, frames));
        for (var volume : store.volumesNear(dimension, eye.x, eye.y, eye.z, DISCOVERY_RANGE)) {
            if (roots.size() >= MAX_ROOTS) break;
            roots.add(volume.root());
        }
        Format format = supportsShips(player) ? Format.SHIP : workshop ? Format.WORKSHOP : HOST_VIEWS.isRemotePresent(player.connection.connection) ? Format.HOST
            : supportsPoses(player) ? Format.POSED : Format.LEGACY;
        roots.removeIf(root -> !format.accepts(root));
        if (format.posed()) DimensionalRifts.collect(player.serverLevel(), eye, roots);
        Snapshot snapshot = new Snapshot(dimension, roots.stream()
            .sorted(Comparator.comparing(root -> root.source().id())).toList());
        if (!snapshot.equals(sent.get(player))) {
            var before = sent.get(player);
            boolean delta = format.workshop() && before != null && before.dimension().equals(dimension)
                && roots.stream().noneMatch(Root::mounted) && before.roots().stream().noneMatch(Root::mounted)
                && WorkshopMotionFeed.send(player,dimension,0,before.roots(),snapshot.roots());
            if (!delta) (format == Format.SHIP ? SHIP_VIEWS : format == Format.WORKSHOP ? WORKSHOP_VIEWS : format == Format.HOST ? HOST_VIEWS : format.posed() ? POSED_VIEWS : channel).send(PacketDistributor.PLAYER.with(() -> player), snapshot);
            sent.put(player, snapshot);
        }
        var looking = player.getLookAngle();
        var inFront = PortalCameraDemand.CHANNEL.isRemotePresent(player.connection.connection)
            ? cameraDemand.visible(player, roots) : roots.stream().filter(root -> {
            if (root.mounted()) return true;
            if (root.workshop() != null) {
                var p = root.workshop().portal();
                var shape = p.blueprint();
                var bounds = shape.markers();
                double radius = shape.ellipsoid() == null ? 0.5 * Math.sqrt(
                    bounds.sizeX()*bounds.sizeX() + bounds.sizeY()*bounds.sizeY() + bounds.sizeZ()*bounds.sizeZ())
                    : shape.ellipsoid().extents().length();
                return p.pose().center().subtract(eye).dot(looking) >= -radius;
            }
            var source = root.source().opening();
            if (root.volume() != null && root.volume().volume().bounds().inflate(1).contains(eye)) return true;
            var toward = Vec3.atCenterOf(root.source().sceneBlock(player.level().getGameTime())).subtract(eye);
            return toward.dot(looking) >= -Math.max(source.width(), source.height());
        }).toList();
        var watched = graph.refresh(player, store, inFront, format, frames);
        appearances.refresh(player, store, roots, watched);
        styles.refresh(player, store, roots, watched);
        var live = watched.stream().filter(root -> !root.inactive()).map(root -> ShipAnchors.sample(root, frames))
            .filter(java.util.Objects::nonNull).toList();
        var hulls = format == Format.SHIP ? ShipTracking.refresh(player, roots, live) : Map.<PortalSection.Key, net.minecraft.server.level.ServerLevel>of();
        var active = sections.update(player, live, watched.size() > inFront.size(), hulls);
        environments.refresh(player, active);
        sceneDemand.refresh(player, active);
        contraptions.refresh(player, active);
        living.refresh(player, active);
    }

    void registerSectionEvents(net.minecraftforge.eventbus.api.IEventBus bus) {
        bus.addListener((net.minecraftforge.registries.IdMappingEvent event) -> sections.invalidateRegistry());
        bus.addListener((net.minecraftforge.event.OnDatapackSyncEvent event) -> {
            if (event.getPlayer() == null) sections.invalidateRegistry();
        });
        bus.addListener((net.minecraftforge.event.level.ChunkEvent.Unload event) -> {
            if (event.getLevel() instanceof net.minecraft.server.level.ServerLevel level
                    && event.getChunk() instanceof net.minecraft.world.level.chunk.LevelChunk chunk) {
                sections.unload(level, chunk);
            }
        });
        bus.addListener((net.minecraftforge.event.level.LevelEvent.Unload event) -> {
            if (event.getLevel() instanceof net.minecraft.server.level.ServerLevel level) sections.unload(level);
        });
    }

    void tick(boolean underPressure) {
        ShipTracking.tick();
        sections.tick(underPressure);
        environments.tick();
    }

    void forget(ServerPlayer player) {
        ShipTracking.forget(player);
        cameraDemand.forget(player);
        sent.remove(player);
        graph.forget(player);
        appearances.forget(player);
        styles.forget(player);
        sections.forget(player);
        environments.forget(player);
        sceneDemand.forget(player);
        contraptions.forget(player);
        living.forget(player);
    }

    void clear() {
        ShipTracking.clear();
        cameraDemand.clear();
        sent.clear();
        graph.clear();
        appearances.clear();
        styles.clear();
        sections.clear();
        environments.clear();
        sceneDemand.clear();
        contraptions.clear();
        living.clear();
    }

    /**
     * A directed view through {@code source}. A mirror's target is its own endpoint. A volume's view has synthetic
     * endpoints at the centres of its two boxes and carries the volume for its surface and mapping.
     */
    record Root(PortalPair.End source, PortalPair.End target, boolean wispy, VolumePortal volume, WorkshopView workshop) {
        boolean mounted() { return source.opening().mount() != null || target.opening().mount() != null; }

        Root(PortalPair.End source, PortalPair.End target, boolean wispy, VolumePortal volume) {
            this(source,target,wispy,volume,null);
        }

        net.minecraft.core.BlockPos destinationBlock(double tick) {
            if (workshop == null) return target.sceneBlock(tick);
            var center = PortalPose.of(target,tick).center;
            return net.minecraft.core.BlockPos.containing(center.x,center.y,center.z);
        }

        BlockPos cameraBlock() {
            return workshop != null && workshop.portal().camera() != null ? workshop.portal().camera().pos() : null;
        }

        boolean faceted() {
            return volume != null && workshop != null && (workshop.portal().kind() == AuthoredPortal.Kind.MIRROR || cameraBlock() != null);
        }

        boolean inactive() { return workshop != null && workshop.inactive(); }

        Root(PortalPair.End source, PortalPair.End target, boolean wispy) {
            this(source, target, wispy, null);
        }

        boolean legacy() {
            return volume == null && !mirror() && source.motion().isRest() && target.motion().isRest();
        }

        boolean mirror() {
            return source.id().equals(target.id());
        }
    }

    static boolean nearExit(PortalPair.Opening exit, PortalPair.Opening source) {
        var origin = source.origin();
        var far = source.farCorner();
        var center = exit.origin();
        return origin.getX() - center.getX() <= DISCOVERY_RANGE && center.getX() - far.getX() <= DISCOVERY_RANGE
            && origin.getY() - center.getY() <= DISCOVERY_RANGE && center.getY() - far.getY() <= DISCOVERY_RANGE
            && origin.getZ() - center.getZ() <= DISCOVERY_RANGE && center.getZ() - far.getZ() <= DISCOVERY_RANGE;
    }

    static boolean nearExit(PortalPair.End exit, PortalPair.End source) {
        if (exit.frame() == null && source.frame() == null) return nearExit(exit.opening(), source.opening());
        var center = PortalPose.of(exit, 0).center;
        var pos = PortalPose.of(source, 0).center;
        return center.distance(pos) <= DISCOVERY_RANGE + Math.max(source.opening().width(), source.opening().height());
    }

    static List<Root> nearby(PortalStore store, ResourceLocation dimension, Vec3 eye, int max, boolean workshop,
                             ShipAnchors.Frames frames) {
        List<PortalDefinition> nearby = new ArrayList<>();
        store.registry().intersecting(dimension, new Box(
            eye.x - DISCOVERY_RANGE, eye.x + DISCOVERY_RANGE,
            eye.y - DISCOVERY_RANGE, eye.y + DISCOVERY_RANGE,
            eye.z - DISCOVERY_RANGE, eye.z + DISCOVERY_RANGE), nearby);
        nearby.sort(Comparator.<PortalDefinition>comparingDouble(portal ->
            eye.distanceToSqr(portal.origin().x(), portal.origin().y(), portal.origin().z()))
            .thenComparing(PortalDefinition::id));
        var combined = new ArrayList<Root>();
        for (var definition : nearby) {
            var root = store.link(definition.id());
            if (root.source().opening().mount() == null && ShipAnchors.sample(root, frames) != null) combined.add(root);
        }
        for (var id : store.mounted(dimension)) {
            var root = store.link(id);
            var live = ShipAnchors.sample(root, frames);
            if (live != null && distance(live.source(), eye) <= DISCOVERY_RANGE + Math.max(root.source().opening().width(), root.source().opening().height()))
                combined.add(root);
        }
        if (workshop) for (var p : store.authored()) {
            var cells = p.blueprint().markers();
            if (!p.pose().dimension().location().equals(dimension)) continue;
            var live = ShipAnchors.sample(p, frames);
            if (live == null || !live.pose().center().closerThan(eye, DISCOVERY_RANGE + Math.max(cells.sizeX(),Math.max(cells.sizeY(),cells.sizeZ())))) continue;
            var root = WorkshopView.root(p,store);
            if (ShipAnchors.sample(root.target(), frames) != null) combined.add(root);
        }
        combined.sort(Comparator.comparingDouble(root -> distance(ShipAnchors.sample(root.source(), frames), eye)));
        return combined.stream().limit(max).toList();
    }

    private static double distance(PortalPair.End end, Vec3 eye) {
        return PortalPose.of(end, 0).center.distance(eye.x, eye.y, eye.z);
    }

    record Snapshot(ResourceLocation dimension, List<Root> roots) {
        private void write(FriendlyByteBuf buffer, Format format) {
            buffer.writeResourceLocation(dimension);
            buffer.writeVarInt(roots.size());
            for (Root root : roots) {
                writeLink(buffer, root, format);
            }
        }

        private static Snapshot read(FriendlyByteBuf buffer, Format format) {
            ResourceLocation dimension = buffer.readResourceLocation();
            int count = buffer.readVarInt();
            if (count < 0 || count > MAX_ROOTS) {
                throw new IllegalArgumentException("Invalid portal view count " + count);
            }
            List<Root> roots = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                var link = readLink(buffer, format);
                if (!link.source().opening().dimension().equals(dimension)) {
                    throw new IllegalArgumentException("Invalid portal view link");
                }
                roots.add(link);
            }
            return new Snapshot(dimension, List.copyOf(roots));
        }

        static void writeLink(FriendlyByteBuf buffer, Root root, Format format) {
            if (format.workshop()) {
                buffer.writeBoolean(root.workshop() != null);
                if (root.workshop() != null) {
                    buffer.writeNbt(WorkshopCodec.save(root.workshop().portal()));
                    writeEnd(buffer,root.target(),format);
                    return;
                }
            }
            if (format.posed()) buffer.writeBoolean(root.volume() != null);
            if (root.volume() != null) {
                root.volume().write(buffer);
                return;
            }
            writeEnd(buffer, root.source(), format);
            if (format.posed()) buffer.writeBoolean(root.mirror());
            if (!root.mirror()) writeEnd(buffer, root.target(), format);
            buffer.writeBoolean(root.wispy());
        }

        static Root readLink(FriendlyByteBuf buffer, Format format) {
            if (format.workshop() && buffer.readBoolean()) {
                var p = WorkshopCodec.read(buffer.readNbt());
                return WorkshopView.root(p,WorkshopView.endpoint(p),readEnd(buffer,format));
            }
            if (format.posed() && buffer.readBoolean()) return VolumePortal.read(buffer).root();
            var source = readEnd(buffer, format);
            var target = format.posed() && buffer.readBoolean() ? source : readEnd(buffer, format);
            if (target != source && source.id().equals(target.id())) {
                throw new IllegalArgumentException("Invalid portal view link");
            }
            return new Root(source, target, buffer.readBoolean());
        }

        static void writeEnd(FriendlyByteBuf buffer, PortalPair.End end, Format format) {
            PortalPair.Opening opening = end.opening();
            buffer.writeUUID(end.id());
            buffer.writeResourceLocation(opening.dimension());
            buffer.writeBlockPos(opening.origin());
            buffer.writeEnum(opening.facing());
            buffer.writeVarInt(opening.width());
            buffer.writeVarInt(opening.height());
            if (format.posed()) PortalCodecs.writeMotion(buffer, end.motion());
            if (format == Format.HOST || format.workshop()) {
                buffer.writeBoolean(end.host() != null);
                if (end.host() != null) buffer.writeResourceLocation(end.host().block()).writeEnum(end.host().face());
            }
            if (format == Format.SHIP) buffer.writeNullable(opening.mount(),
                (out, mount) -> out.writeUUID(mount.vessel()).writeBlockPos(mount.support()));
        }

        static PortalPair.End readEnd(FriendlyByteBuf buffer, Format format) {
            var id = buffer.readUUID();
            var opening = new PortalPair.Opening(buffer.readResourceLocation(), buffer.readBlockPos(),
                buffer.readEnum(Direction.class), buffer.readVarInt(), buffer.readVarInt());
            var motion = format.posed() ? PortalCodecs.readMotion(buffer) : art.arcane.portalforge.api.PortalMotion.REST;
            var host = (format == Format.HOST || format.workshop()) && buffer.readBoolean()
                ? new art.arcane.portalforge.api.PortalHostFace(buffer.readResourceLocation(), buffer.readEnum(Direction.class)) : null;
            var end = new PortalPair.End(id, opening, motion, host);
            return format != Format.SHIP ? end : end.mounted(buffer.readNullable(input ->
                new art.arcane.portalforge.api.PortalMount(input.readUUID(), input.readBlockPos())));
        }
    }
}
