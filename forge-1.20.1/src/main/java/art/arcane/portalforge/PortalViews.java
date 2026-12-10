package art.arcane.portalforge;

import art.arcane.optics.math.Box;
import art.arcane.optics.portal.PortalDefinition;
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
    private final PortalSectionFeed sections = new PortalSectionFeed(channel);
    private final PortalEnvironments environments = new PortalEnvironments();
    private final PortalGraph graph = new PortalGraph();
    private final PortalAppearanceFeed appearances = new PortalAppearanceFeed();
    private final PortalSceneDemand sceneDemand = new PortalSceneDemand();
    private final PortalContraptions contraptions = new PortalContraptions();

    PortalViews() {
        channel.messageBuilder(Snapshot.class, 0, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(Snapshot::write)
            .decoder(Snapshot::read)
            .consumerMainThread((snapshot, context) -> {
                ClientPortalViews.replace(snapshot);
                context.get().setPacketHandled(true);
            }).add();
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

    void refresh(ServerPlayer player) {
        if (!channel.isRemotePresent(player.connection.connection)) {
            return;
        }
        ResourceLocation dimension = player.serverLevel().dimension().location();
        PortalStore store = PortalStore.get(player.serverLevel().getServer());
        var eye = player.getEyePosition();
        var roots = nearby(store, dimension, eye, MAX_ROOTS);
        Snapshot snapshot = new Snapshot(dimension, roots.stream()
            .sorted(Comparator.comparing(root -> root.source().id())).toList());
        if (!snapshot.equals(sent.get(player))) {
            channel.send(PacketDistributor.PLAYER.with(() -> player), snapshot);
            sent.put(player, snapshot);
        }
        var looking = player.getLookAngle();
        var inFront = roots.stream().filter(root -> {
            var source = root.source().opening();
            var toward = Vec3.atCenterOf(source.origin()).subtract(eye);
            return toward.dot(looking) >= -Math.max(source.width(), source.height());
        }).toList();
        var watched = graph.refresh(player, store, inFront);
        appearances.refresh(player, store, roots, watched);
        var active = sections.update(player, watched, watched.size() > inFront.size());
        environments.refresh(player, active);
        sceneDemand.refresh(player, active);
        contraptions.refresh(player, active);
    }

    void tick() {
        sections.tick();
        environments.tick();
    }

    void forget(ServerPlayer player) {
        sent.remove(player);
        graph.forget(player);
        appearances.forget(player);
        sections.forget(player);
        environments.forget(player);
        sceneDemand.forget(player);
        contraptions.forget(player);
    }

    void clear() {
        sent.clear();
        graph.clear();
        appearances.clear();
        sections.clear();
        environments.clear();
        sceneDemand.clear();
        contraptions.clear();
    }

    record Root(PortalPair.End source, PortalPair.End target, boolean wispy) {}

    static boolean nearExit(PortalPair.Opening exit, PortalPair.Opening source) {
        var origin = source.origin();
        var far = source.farCorner();
        var center = exit.origin();
        return origin.getX() - center.getX() <= DISCOVERY_RANGE && center.getX() - far.getX() <= DISCOVERY_RANGE
            && origin.getY() - center.getY() <= DISCOVERY_RANGE && center.getY() - far.getY() <= DISCOVERY_RANGE
            && origin.getZ() - center.getZ() <= DISCOVERY_RANGE && center.getZ() - far.getZ() <= DISCOVERY_RANGE;
    }

    static List<Root> nearby(PortalStore store, ResourceLocation dimension, Vec3 eye, int max) {
        List<PortalDefinition> nearby = new ArrayList<>();
        store.registry().intersecting(dimension, new Box(
            eye.x - DISCOVERY_RANGE, eye.x + DISCOVERY_RANGE,
            eye.y - DISCOVERY_RANGE, eye.y + DISCOVERY_RANGE,
            eye.z - DISCOVERY_RANGE, eye.z + DISCOVERY_RANGE), nearby);
        nearby.sort(Comparator.<PortalDefinition>comparingDouble(portal ->
            eye.distanceToSqr(portal.origin().x(), portal.origin().y(), portal.origin().z()))
            .thenComparing(PortalDefinition::id));
        return nearby.stream().limit(max).map(portal -> store.link(portal.id())).toList();
    }

    record Snapshot(ResourceLocation dimension, List<Root> roots) {
        private void write(FriendlyByteBuf buffer) {
            buffer.writeResourceLocation(dimension);
            buffer.writeVarInt(roots.size());
            for (Root root : roots) {
                writeLink(buffer, root);
            }
        }

        private static Snapshot read(FriendlyByteBuf buffer) {
            ResourceLocation dimension = buffer.readResourceLocation();
            int count = buffer.readVarInt();
            if (count < 0 || count > MAX_ROOTS) {
                throw new IllegalArgumentException("Invalid portal view count " + count);
            }
            List<Root> roots = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                var link = readLink(buffer);
                if (!link.source().opening().dimension().equals(dimension)) {
                    throw new IllegalArgumentException("Invalid portal view link");
                }
                roots.add(link);
            }
            return new Snapshot(dimension, List.copyOf(roots));
        }

        static void writeLink(FriendlyByteBuf buffer, Root root) {
            writeEnd(buffer, root.source());
            writeEnd(buffer, root.target());
            buffer.writeBoolean(root.wispy());
        }

        static Root readLink(FriendlyByteBuf buffer) {
            var source = readEnd(buffer);
            var target = readEnd(buffer);
            if (source.id().equals(target.id())) {
                throw new IllegalArgumentException("Invalid portal view link");
            }
            return new Root(source, target, buffer.readBoolean());
        }

        private static void writeEnd(FriendlyByteBuf buffer, PortalPair.End end) {
            PortalPair.Opening opening = end.opening();
            buffer.writeUUID(end.id());
            buffer.writeResourceLocation(opening.dimension());
            buffer.writeBlockPos(opening.origin());
            buffer.writeEnum(opening.facing());
            buffer.writeVarInt(opening.width());
            buffer.writeVarInt(opening.height());
        }

        private static PortalPair.End readEnd(FriendlyByteBuf buffer) {
            var id = buffer.readUUID();
            return new PortalPair.End(id, new PortalPair.Opening(buffer.readResourceLocation(), buffer.readBlockPos(),
                buffer.readEnum(Direction.class), buffer.readVarInt(), buffer.readVarInt()));
        }
    }
}
