package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalShips;
import art.arcane.portalforge.api.PortalFrame;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import org.joml.Vector3dc;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class ShipTracking {
    static final int MAX_SHIPS = 16;
    static final int MAX_SECTIONS = 192;
    private static final Map<ServerPlayer, Set<Vector3dc>> observers = new IdentityHashMap<>();
    private static final Map<ServerPlayer, Map<UUID, ServerLevel>> scenes = new IdentityHashMap<>();
    private static final Map<ServerPlayer, Set<UUID>> ready = new IdentityHashMap<>();
    private static long sequence;

    private ShipTracking() {}

    public static boolean watches(Player player, Vector3dc position) {
        var ships = observers.get(player);
        return ships != null && ships.contains(position);
    }

    static void register() {
        VesselSync.register();
        PortalViews.SHIP_VIEWS.messageBuilder(Arrival.class, 4, NetworkDirection.PLAY_TO_CLIENT)
            .encoder((arrival, buffer) -> {
                buffer.writeNullable(arrival.id(), FriendlyByteBuf::writeUUID);
                writeVec(buffer, arrival.inherited());
                writeVec(buffer, arrival.anchor());
            }).decoder(buffer -> new Arrival(buffer.readNullable(FriendlyByteBuf::readUUID), readVec(buffer), readVec(buffer)))
            .consumerMainThread((arrival, context) -> {
                ClientShips.arrival(arrival);
                context.get().setPacketHandled(true);
            }).add();
        PortalViews.SHIP_VIEWS.messageBuilder(Batch.class, 2, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(Batch::write).decoder(Batch::read).consumerMainThread((batch, context) -> {
                ClientShips.update(batch);
                context.get().setPacketHandled(true);
            }).add();
        PortalViews.SHIP_VIEWS.messageBuilder(Ready.class, 3, NetworkDirection.PLAY_TO_SERVER)
            .encoder((ack, buffer) -> buffer.writeUUID(ack.id())).decoder(buffer -> new Ready(buffer.readUUID()))
            .consumerMainThread((ack, context) -> {
                var player = context.get().getSender();
                if (player != null && scenes.getOrDefault(player, Map.of()).get(ack.id()) == player.serverLevel()
                    && PortalShips.tracking(player, ack.id())) ready.computeIfAbsent(player, ignored -> new HashSet<>()).add(ack.id());
                context.get().setPacketHandled(true);
            }).add();
    }

    static boolean ready(ServerPlayer player, UUID id) {
        return ready.getOrDefault(player, Set.of()).contains(id) && PortalShips.tracking(player, id);
    }

    record Arrival(UUID id, Vec3 inherited, Vec3 anchor) {}

    static void arrival(ServerPlayer player, PortalShips.Ship carrier, Vec3 inherited) {
        var anchor = carrier == null ? Vec3.ZERO : carrier.storage(carrier.current().local(player.position()));
        PortalViews.SHIP_VIEWS.send(PacketDistributor.PLAYER.with(() -> player),
            new Arrival(carrier == null ? null : carrier.id(), inherited, anchor));
    }

    static ResourceLocation mesh(UUID id) { return ResourceLocation.tryParse("optics_ship:" + id); }

    static Map<PortalSection.Key, ServerLevel> refresh(ServerPlayer player, List<PortalViews.Root> roots, List<PortalViews.Root> watched) {
        if (!PortalShips.available()) return Map.of();
        Map<UUID, ServerLevel> ids = new LinkedHashMap<>();
        VesselSync.include(player, ids, watched);
        for (var root : roots) include(player, ids, root);
        for (var root : watched) include(player, ids, root);
        for (var root : watched) {
            if (ids.size() >= MAX_SHIPS) break;
            var target = root.target().opening();
            var level = player.server.getLevel(ResourceKey.create(Registries.DIMENSION, target.dimension()));
            if (level == null) continue;
            var bounds = new AABB(root.destinationBlock(player.level().getGameTime())).inflate(96);
            for (var ship : PortalShips.intersecting(level, bounds)) {
                ids.put(ship.id(), level);
                if (ids.size() >= MAX_SHIPS) break;
            }
        }
        var previous = scenes.getOrDefault(player, Map.of());
        if (!previous.equals(ids)) send(player, ids);
        VesselSync.publish(player, ids);
        if (ids.isEmpty()) {
            forget(player);
            return Map.of();
        }
        scenes.put(player, ids);
        if (ready.containsKey(player)) ready.get(player).removeIf(id -> ids.get(id) != player.serverLevel() || !PortalShips.tracking(player, id));
        return Native.subscribe(player, ids);
    }

    private static void include(ServerPlayer player, Map<UUID, ServerLevel> ids, PortalViews.Root root) {
        for (var end : List.of(root.source(), root.target())) {
            var opening = end.opening();
            if (opening.mount() == null || ids.size() >= MAX_SHIPS) continue;
            var level = player.server.getLevel(ResourceKey.create(Registries.DIMENSION, opening.dimension()));
            if (level != null) ids.put(opening.mount().vessel(), level);
        }
    }

    static void tick() {
        scenes.forEach((player, ids) -> {
            if (due(player.tickCount, player.serverLevel(), ids.values())) send(player, ids);
        });
    }

    static boolean due(int tick, ServerLevel local, java.util.Collection<ServerLevel> worlds) {
        return tick % 20 == 0 || worlds.stream().anyMatch(level -> level != local);
    }

    private static void send(ServerPlayer player, Map<UUID, ServerLevel> ids) {
        var samples = new ArrayList<Sample>();
        ids.forEach((id, level) -> {
            var ship = PortalShips.get(level, id);
            if (ship != null) samples.add(new Sample(id, level.dimension().location(), ship.origin(),
                level == player.serverLevel() ? null : ship.current()));
        });
        PortalViews.SHIP_VIEWS.send(PacketDistributor.PLAYER.with(() -> player),
            new Batch(++sequence, player.server.overworld().getGameTime(), samples));
    }

    static List<PortalShips.Ship> ships(ServerPlayer player, ServerLevel level) {
        return scenes.getOrDefault(player, Map.of()).entrySet().stream().filter(entry -> entry.getValue() == level)
            .map(entry -> PortalShips.get(level, entry.getKey())).filter(java.util.Objects::nonNull).toList();
    }

    static PortalShips.Ship aboard(ServerPlayer observer, Entity entity) {
        return scenes.containsKey(observer) ? Native.aboard(observer, entity) : null;
    }

    static Map<UUID, ServerLevel> scene(ServerPlayer player) { return scenes.getOrDefault(player, Map.of()); }
    static void forget(ServerPlayer player) { observers.remove(player); scenes.remove(player); ready.remove(player); VesselSync.forget(player); }
    static void clear() { observers.clear(); scenes.clear(); ready.clear(); VesselSync.clear(); }

    record Ready(UUID id) {}
    record Sample(UUID id, ResourceLocation world, BlockPos origin, PortalFrame remote) {}
    record Batch(long sequence, long tick, List<Sample> samples) {
        void write(FriendlyByteBuf buffer) {
            buffer.writeVarLong(sequence).writeVarLong(tick).writeVarInt(samples.size());
            for (var sample : samples) {
                buffer.writeUUID(sample.id()).writeResourceLocation(sample.world()).writeBlockPos(sample.origin());
                buffer.writeNullable(sample.remote(), ShipTracking::writeFrame);
            }
        }

        static Batch read(FriendlyByteBuf buffer) {
            long sequence = buffer.readVarLong();
            long tick = buffer.readVarLong();
            int count = buffer.readVarInt();
            if (count < 0 || count > MAX_SHIPS) throw new IllegalArgumentException("Invalid portal fleet size");
            var samples = new ArrayList<Sample>(count);
            for (int index = 0; index < count; index++) samples.add(new Sample(buffer.readUUID(),
                buffer.readResourceLocation(), buffer.readBlockPos(), buffer.readNullable(ShipTracking::readFrame)));
            return new Batch(sequence, tick, List.copyOf(samples));
        }
    }

    static void writeFrame(FriendlyByteBuf buffer, PortalFrame frame) {
        writeVec(buffer, frame.center());
        buffer.writeDouble(frame.qx()).writeDouble(frame.qy()).writeDouble(frame.qz()).writeDouble(frame.qw());
        writeVec(buffer, frame.pivot());
        writeVec(buffer, frame.linearPerTick());
        writeVec(buffer, frame.angularPerTick());
    }

    static PortalFrame readFrame(FriendlyByteBuf buffer) {
        return new PortalFrame(readVec(buffer), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(),
            readVec(buffer), readVec(buffer), readVec(buffer));
    }

    static void writeVec(FriendlyByteBuf buffer, Vec3 value) { buffer.writeDouble(value.x).writeDouble(value.y).writeDouble(value.z); }
    static Vec3 readVec(FriendlyByteBuf buffer) { return new Vec3(buffer.readDouble(), buffer.readDouble(), buffer.readDouble()); }

    private static final class Native {
        static PortalShips.Ship aboard(ServerPlayer observer, Entity entity) {
            var carrier = dev.ryanhcode.sable.Sable.HELPER.getTrackingSubLevel(entity);
            if (carrier == null && entity.getVehicle() != null) {
                var ship = PortalShips.containing(entity.level(), entity.getVehicle().blockPosition());
                return ship != null && scenes.get(observer).containsKey(ship.id()) ? ship : null;
            }
            return carrier != null && scenes.get(observer).containsKey(carrier.getUniqueId())
                ? PortalShips.get(entity.level(), carrier.getUniqueId()) : null;
        }

        static Map<PortalSection.Key, ServerLevel> subscribe(ServerPlayer player, Map<UUID, ServerLevel> ids) {
            Set<Vector3dc> positions = Collections.newSetFromMap(new IdentityHashMap<>());
            Map<PortalSection.Key, ServerLevel> sections = new LinkedHashMap<>();
            for (var entry : ids.entrySet()) {
                var level = entry.getValue();
                var container = SubLevelContainer.getContainer(level);
                var ship = container == null ? null : container.getSubLevel(entry.getKey());
                if (ship == null || ship.isRemoved()) continue;
                if (level == player.serverLevel()) positions.add(ship.logicalPose().position());
                var mesh = mesh(entry.getKey());
                for (var holder : ship.getPlot().getLoadedChunks()) {
                    if (sections.size() >= MAX_SECTIONS) break;
                    var chunk = holder.getChunk();
                    if (chunk == null) continue;
                    var pos = chunk.getPos();
                    for (int index = 0; index < chunk.getSections().length && sections.size() < MAX_SECTIONS; index++) {
                        if (chunk.getSection(index).hasOnlyAir()) continue;
                        sections.put(new PortalSection.Key(mesh, SectionPos.asLong(pos.x, chunk.getSectionYFromSectionIndex(index), pos.z)), level);
                    }
                }
            }
            observers.put(player, positions);
            return sections;
        }
    }
}
