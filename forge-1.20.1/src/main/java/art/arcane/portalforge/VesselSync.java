package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalFrame;
import art.arcane.portalforge.api.PortalShips;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class VesselSync {
    private static final Map<ServerLevel, Map<UUID, Slice>> cutting = new IdentityHashMap<>();
    private static final Map<ServerPlayer, Map<UUID, Slice>> sent = new IdentityHashMap<>();
    private static long sequence;

    record Slice(PortalFrame mapping, Vec3 normal) {
        Vec3 exitNormal() { return mapping.worldVector(normal).scale(-1); }
        Slice reverse() {
            return new Slice(new PortalFrame(mapping.pivot(), mapping.rotation().conjugate(), mapping.center(),
                Vec3.ZERO, Vec3.ZERO), exitNormal());
        }
        double distance(Vec3 point) { return point.subtract(mapping.pivot()).dot(normal); }
        boolean near(Vec3 eye) {
            return eye.distanceToSqr(mapping.pivot()) < 160 * 160 || eye.distanceToSqr(mapping.center()) < 160 * 160;
        }
    }

    record State(long sequence, Map<UUID, Slice> slices) {
        void write(FriendlyByteBuf buffer) {
            buffer.writeVarLong(sequence).writeVarInt(slices.size());
            slices.forEach((id, slice) -> {
                buffer.writeUUID(id);
                ShipTracking.writeFrame(buffer, slice.mapping);
                ShipTracking.writeVec(buffer, slice.normal);
            });
        }

        static State read(FriendlyByteBuf buffer) {
            var sequence = buffer.readVarLong();
            var slices = new HashMap<UUID, Slice>();
            for (int left = count(buffer); left > 0; left--) slices.put(buffer.readUUID(),
                new Slice(ShipTracking.readFrame(buffer), ShipTracking.readVec(buffer)));
            return new State(sequence, Map.copyOf(slices));
        }
    }

    record Jump(long sequence, ResourceLocation world, int tick, Map<UUID, PortalFrame> destinations, List<Integer> crew,
                PortalFrame mapping) {
        void write(FriendlyByteBuf buffer) {
            buffer.writeVarLong(sequence).writeResourceLocation(world).writeInt(tick);
            buffer.writeVarInt(destinations.size());
            destinations.forEach((id, frame) -> {
                buffer.writeUUID(id);
                ShipTracking.writeFrame(buffer, frame);
            });
            buffer.writeCollection(crew, FriendlyByteBuf::writeVarInt);
            ShipTracking.writeFrame(buffer, mapping);
        }

        static Jump read(FriendlyByteBuf buffer) {
            long sequence = buffer.readVarLong();
            var world = buffer.readResourceLocation();
            int tick = buffer.readInt();
            var destinations = new HashMap<UUID, PortalFrame>();
            for (int left = count(buffer); left > 0; left--) destinations.put(buffer.readUUID(), ShipTracking.readFrame(buffer));
            return new Jump(sequence, world, tick, Map.copyOf(destinations), buffer.readList(FriendlyByteBuf::readVarInt),
                ShipTracking.readFrame(buffer));
        }
    }

    private static int count(FriendlyByteBuf buffer) {
        int count = buffer.readVarInt();
        if (count < 0 || count > ShipTracking.MAX_SHIPS) throw new IllegalArgumentException("Invalid crossing fleet");
        return count;
    }

    static void register() {
        PortalViews.SHIP_VIEWS.messageBuilder(State.class, 5, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(State::write).decoder(State::read).consumerMainThread((state, context) -> {
                ClientTransit.state(state);
                context.get().setPacketHandled(true);
            }).add();
        PortalViews.SHIP_VIEWS.messageBuilder(Jump.class, 6, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(Jump::write).decoder(Jump::read).consumerMainThread((jump, context) -> {
                ClientTransit.jump(jump);
                context.get().setPacketHandled(true);
            }).add();
    }

    static void unload(ServerLevel level) { cutting.remove(level); }
    static boolean crossing(ServerLevel level, UUID id) { return cutting.getOrDefault(level, Map.of()).containsKey(id); }
    static void forget(ServerPlayer player) { sent.remove(player); }
    static void clear() { sent.clear(); cutting.clear(); }

    static void finish(ServerLevel level, Map<UUID, Slice> slices) {
        if (slices.equals(cutting.getOrDefault(level, Map.of()))) return;
        if (slices.isEmpty()) cutting.remove(level);
        else cutting.put(level, Map.copyOf(slices));
        for (var player : level.getServer().getPlayerList().getPlayers()) {
            if (PortalViews.supportsShips(player)) publish(player, ShipTracking.scene(player));
        }
    }

    static void include(ServerPlayer player, Map<UUID, ServerLevel> ids, List<PortalViews.Root> watched) {
        if (cutting.isEmpty()) return;
        include(player.serverLevel(), player.position(), ids);
        for (var root : watched) {
            var level = player.server.getLevel(ResourceKey.create(Registries.DIMENSION, root.target().opening().dimension()));
            if (level != null) include(level, Vec3.atCenterOf(root.destinationBlock(level.getGameTime())), ids);
        }
    }

    private static void include(ServerLevel level, Vec3 eye, Map<UUID, ServerLevel> ids) {
        cutting.getOrDefault(level, Map.of()).forEach((id, slice) -> {
            if (ids.size() < ShipTracking.MAX_SHIPS && slice.near(eye)) ids.put(id, level);
        });
    }

    static void publish(ServerPlayer player, Map<UUID, ServerLevel> ids) {
        if (cutting.isEmpty() && !sent.containsKey(player)) return;
        var visible = new HashMap<UUID, Slice>();
        ids.forEach((id, level) -> {
            var slice = cutting.getOrDefault(level, Map.of()).get(id);
            if (slice != null) visible.put(id, slice);
        });
        if (visible.equals(sent.getOrDefault(player, Map.of()))) return;
        if (visible.isEmpty()) sent.remove(player);
        else sent.put(player, visible);
        PortalViews.SHIP_VIEWS.send(PacketDistributor.PLAYER.with(() -> player), new State(++sequence, Map.copyOf(visible)));
    }

    static void jump(ServerLevel level, List<VesselManifest.Body> parts, Map<UUID, PortalFrame> destinations,
                     PortalFrame mapping, List<VesselManifest.Rider> riders) {
        int tick = dev.ryanhcode.sable.api.sublevel.SubLevelContainer.getContainer(level).trackingSystem().getInterpolationTick();
        for (var player : level.getServer().getPlayerList().getPlayers()) {
            if (!PortalViews.supportsShips(player)) continue;
            var visible = new HashMap<UUID, PortalFrame>();
            for (var part : parts) {
                if (ShipTracking.scene(player).get(part.id()) == level || player.serverLevel() == level && PortalShips.tracking(player, part.id()))
                    visible.put(part.id(), destinations.get(part.id()));
            }
            var crew = riders.stream().map(rider -> rider.entity().getId()).toList();
            while (!visible.isEmpty()) {
                var packet = new HashMap<UUID, PortalFrame>();
                var iterator = visible.entrySet().iterator();
                while (iterator.hasNext() && packet.size() < ShipTracking.MAX_SHIPS) {
                    var entry = iterator.next();
                    packet.put(entry.getKey(), entry.getValue());
                    iterator.remove();
                }
                PortalViews.SHIP_VIEWS.send(PacketDistributor.PLAYER.with(() -> player),
                    new Jump(++sequence, level.dimension().location(), tick, Map.copyOf(packet), crew, mapping));
                crew = List.of();
            }
        }
    }
}
