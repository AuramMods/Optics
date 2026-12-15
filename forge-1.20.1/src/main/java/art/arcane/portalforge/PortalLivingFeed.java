package art.arcane.portalforge;

import io.netty.buffer.Unpooled;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.*;

/** Vanilla public entity data for living models around authorized destination openings. */
final class PortalLivingFeed {
    private static final boolean PROBE = Boolean.getBoolean("optics.portal.entityProbe");
    private static final int LIMIT = 128;
    private static final int APPEARANCE_BYTES = 262144;
    private final net.minecraftforge.network.simple.SimpleChannel channel = NetworkRegistry.ChannelBuilder
        .named(ResourceLocation.tryParse(OpticsPortals.ID + ":living_views")).networkProtocolVersion(() -> "1")
        .clientAcceptedVersions(NetworkRegistry.acceptMissingOr("1")).serverAcceptedVersions(NetworkRegistry.acceptMissingOr("1")).simpleChannel();
    private final Map<ServerPlayer, Map<UUID, Known>> observers = new IdentityHashMap<>();
    private final Map<LivingEntity, Appearance> appearances = new WeakHashMap<>();

    PortalLivingFeed() {
        channel.messageBuilder(Update.class, 0, NetworkDirection.PLAY_TO_CLIENT).encoder(Update::write)
            .decoder(Update::read).consumerMainThread((update, context) -> {
                ClientPortalLiving.update(update);
                context.get().setPacketHandled(true);
            }).add();
    }

    void refresh(ServerPlayer player, List<PortalViews.Root> watched) {
        if (!channel.isRemotePresent(player.connection.connection)) return;
        var previous = observers.getOrDefault(player, Map.of());
        var scene = ShipTracking.scene(player);
        if (watched.isEmpty() && previous.isEmpty() && scene.isEmpty()) return;
        var next = new LinkedHashMap<UUID, Known>();
        var server = player.serverLevel().getServer();
        long now = server.overworld().getGameTime();
        record Region(net.minecraft.server.level.ServerLevel world, Vec3 center, UUID vessel) {}
        var regions = new LinkedHashMap<PortalSection.Key, Region>();
        scene.forEach((id, world) -> {
            if (!VesselSync.crossing(world, id)) return;
            var ship = art.arcane.portalforge.api.PortalShips.get(world, id);
            if (ship != null) regions.put(new PortalSection.Key(ShipTracking.mesh(id), 0), new Region(world, ship.current().center(), id));
        });
        for (var view : watched) {
            var dim = view.target().opening().dimension();
            var pos = view.destinationBlock(now);
            var world = server.getLevel(ResourceKey.create(Registries.DIMENSION, dim));
            if (world == null) continue;
            regions.putIfAbsent(new PortalSection.Key(dim, net.minecraft.core.SectionPos.asLong(pos)), new Region(world, Vec3.atCenterOf(pos), null));
        }
        for (var region : regions.values()) {
            var world = region.world();
            var dim = world.dimension().location();
            var center = region.center();
            var bounds = new AABB(center, center).inflate(region.vessel() == null ? 32 : 96);
            var nearby = world.getEntitiesOfClass(LivingEntity.class, bounds,
                e -> e.isAlive() && !e.isSpectator() && !e.isInvisibleTo(player) && e.broadcastToPlayer(player));
            nearby.sort(Comparator.comparingDouble(e -> e.distanceToSqr(center)));
            for (var entity : nearby) {
                if (next.containsKey(entity.getUUID())) continue;
                var carrier = ShipTracking.aboard(player, entity);
                if (region.vessel() != null && (carrier == null || !carrier.id().equals(region.vessel()))) continue;
                var appearance = appearances.get(entity);
                if (appearance == null || now - appearance.tick() >= 4) {
                    byte[] bytes = encodeAppearance(entity);
                    // Reuse unchanged equipment and data across observers and updates.
                    if (appearance != null && Arrays.equals(appearance.bytes(), bytes)) bytes = appearance.bytes();
                    appearance = new Appearance(now, bytes);
                    appearances.put(entity, appearance);
                }
                if (appearance.bytes() == null) continue;
                var position = entity.blockPosition();
                int light = world.getBrightness(LightLayer.BLOCK, position) + 16 * world.getBrightness(LightLayer.SKY, position);
                var location = carrier == null ? entity.position() : carrier.current().local(entity.position());
                var pose = new Pose(carrier == null ? dim : ShipTracking.mesh(carrier.id()), entity.getId(), location, entity.getYRot(), entity.getXRot(), entity.yBodyRot,
                    entity.yHeadRot, entity.walkAnimation.speed(), light);
                var known = new Known(pose, appearance.bytes());
                var old = previous.get(entity.getUUID());
                boolean changed = old == null || !Arrays.equals(old.appearance(), known.appearance());
                if (changed || !pose.equals(old.pose()))
                    send(player, new Update(entity.getUUID(), pose, changed ? known.appearance() : null));
                next.put(entity.getUUID(), known);
                if (next.size() == LIMIT) break;
            }
            if (next.size() == LIMIT) break;
        }
        for (var id : previous.keySet()) if (!next.containsKey(id)) send(player, new Update(id, null, null));
        if (next.isEmpty()) observers.remove(player);
        else observers.put(player, next);
    }

    private static byte[] encodeAppearance(LivingEntity entity) {
        var out = new FriendlyByteBuf(Unpooled.buffer());
        try {
            out.writeResourceLocation(Objects.requireNonNull(ForgeRegistries.ENTITY_TYPES.getKey(entity.getType())));
            var values = entity.getEntityData().getNonDefaultValues();
            out.writeVarInt(values == null ? 0 : values.size());
            if (values != null) values.forEach(v -> v.write(out));
            for (var slot : EquipmentSlot.values()) out.writeItem(entity.getItemBySlot(slot));
            if (out.readableBytes() > APPEARANCE_BYTES) return null;
            byte[] bytes = new byte[out.readableBytes()];
            out.readBytes(bytes);
            return bytes;
        } finally { out.release(); }
    }

    private void send(ServerPlayer player, Update update) {
        if (PROBE && (update.pose() == null || update.appearance() != null))
            com.mojang.logging.LogUtils.getLogger().info("Optics living model {} {}", update.id(),
                update.pose() == null ? "removed" : update.pose().dimension());
        channel.send(PacketDistributor.PLAYER.with(() -> player), update);
    }

    void forget(ServerPlayer player) {
        var known = observers.remove(player);
        if (known != null && channel.isRemotePresent(player.connection.connection))
            for (var id : known.keySet()) send(player, new Update(id, null, null));
    }

    void clear() {
        observers.clear();
        appearances.clear();
    }

    private record Known(Pose pose, byte[] appearance) {}
    private record Appearance(long tick, byte[] bytes) {}
    record Pose(ResourceLocation dimension, int entityId, Vec3 position, float yaw, float pitch, float body, float head, float walk, int light) {}
    record Update(UUID id, Pose pose, byte[] appearance) {
        void write(FriendlyByteBuf out) {
            out.writeUUID(id);
            out.writeBoolean(pose != null);
            if (pose == null) return;
            out.writeResourceLocation(pose.dimension()).writeVarInt(pose.entityId());
            out.writeDouble(pose.position().x).writeDouble(pose.position().y).writeDouble(pose.position().z);
            out.writeFloat(pose.yaw()).writeFloat(pose.pitch()).writeFloat(pose.body()).writeFloat(pose.head())
                .writeFloat(pose.walk()).writeByte(pose.light());
            out.writeBoolean(appearance != null);
            if (appearance != null) out.writeByteArray(appearance);
        }
        static Update read(FriendlyByteBuf in) {
            UUID id = in.readUUID();
            if (!in.readBoolean()) return new Update(id, null, null);
            var pose = new Pose(in.readResourceLocation(), in.readVarInt(), new Vec3(in.readDouble(), in.readDouble(), in.readDouble()),
                in.readFloat(), in.readFloat(), in.readFloat(), in.readFloat(), in.readFloat(), in.readUnsignedByte());
            return new Update(id, pose, in.readBoolean() ? in.readByteArray(APPEARANCE_BYTES) : null);
        }
    }
}
