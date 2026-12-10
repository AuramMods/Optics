package art.arcane.portalforge;

import art.arcane.optics.math.Box;
import art.arcane.optics.portal.PortalDefinition;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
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
    private static final int MAX_ROOTS = 64;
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
        ResourceLocation dimension = player.serverLevel().dimension().location();
        PortalStore store = PortalStore.get(player.serverLevel().getServer());
        var eye = player.getEyePosition();
        List<PortalDefinition> nearby = new ArrayList<>();
        store.registry().intersecting(dimension, new Box(
            eye.x - DISCOVERY_RANGE, eye.x + DISCOVERY_RANGE,
            eye.y - DISCOVERY_RANGE, eye.y + DISCOVERY_RANGE,
            eye.z - DISCOVERY_RANGE, eye.z + DISCOVERY_RANGE), nearby);
        nearby.sort(Comparator.comparingDouble(portal ->
            eye.distanceToSqr(portal.origin().x(), portal.origin().y(), portal.origin().z())));
        List<Root> roots = new ArrayList<>(Math.min(nearby.size(), MAX_ROOTS));
        for (PortalDefinition portal : nearby) {
            if (roots.size() == MAX_ROOTS) {
                break;
            }
            PortalPair pair = store.find(portal.id());
            boolean first = pair.first().id().equals(portal.id());
            roots.add(first ? new Root(pair.first(), pair.second(), pair.wispy())
                : new Root(pair.second(), pair.first(), pair.wispy()));
        }
        Snapshot snapshot = new Snapshot(dimension, roots.stream()
            .sorted(Comparator.comparing(root -> root.source().id())).toList());
        if (!snapshot.equals(sent.get(player))) {
            channel.send(PacketDistributor.PLAYER.with(() -> player), snapshot);
            sent.put(player, snapshot);
        }
        var active = sections.update(player, roots);
        environments.refresh(player, active);
    }

    void tick() {
        sections.tick();
        environments.tick();
    }

    void forget(ServerPlayer player) {
        sent.remove(player);
        sections.forget(player);
        environments.forget(player);
    }

    void clear() {
        sent.clear();
        sections.clear();
        environments.clear();
    }

    record Root(PortalPair.End source, PortalPair.End target, boolean wispy) {}

    record Snapshot(ResourceLocation dimension, List<Root> roots) {
        private void write(FriendlyByteBuf buffer) {
            buffer.writeResourceLocation(dimension);
            buffer.writeVarInt(roots.size());
            for (Root root : roots) {
                writeEnd(buffer, root.source());
                writeEnd(buffer, root.target());
                buffer.writeBoolean(root.wispy());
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
                var source = readEnd(buffer);
                var target = readEnd(buffer);
                if (!source.opening().dimension().equals(dimension) || source.id().equals(target.id())) {
                    throw new IllegalArgumentException("Invalid portal view link");
                }
                roots.add(new Root(source, target, buffer.readBoolean()));
            }
            return new Snapshot(dimension, List.copyOf(roots));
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
