package art.arcane.portalforge;

import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.*;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.*;

/** Remote models have no client world registration or simulation. Locally tracked entities use their live animation. */
final class ClientPortalLiving {
    private static final Map<UUID, Actor> actors = new LinkedHashMap<>();
    static Collection<Actor> actors() { return actors.values(); }
    static void reset() { actors.clear(); }

    static void update(PortalLivingFeed.Update message) {
        if (message.pose() == null) {
            actors.remove(message.id());
            return;
        }
        var previous = actors.get(message.id());
        if (message.appearance() == null && previous == null) return;
        var actor = previous != null ? previous : new Actor(message.id());
        if (message.appearance() != null) {
            actor.appearance = message.appearance();
            actor.remote = null;
        }
        var level = Minecraft.getInstance().level;
        double now = level == null ? 0 : level.getGameTime() + Minecraft.getInstance().getFrameTime();
        boolean interpolate = actor.pose != null && actor.pose.dimension().equals(message.pose().dimension())
            && actor.pose.position().distanceToSqr(message.pose().position()) < 64;
        actor.start = interpolate ? actor.position(now) : message.pose().position();
        actor.startYaw = interpolate ? actor.body(now) : message.pose().body();
        actor.began = now;
        actor.pose = message.pose();
        actors.put(message.id(), actor);
    }

    static final class Actor {
        final UUID id;
        PortalLivingFeed.Pose pose;
        private LivingEntity remote;
        private byte[] appearance;
        private Vec3 start;
        private float startYaw;
        private double began;
        private long walked = Long.MIN_VALUE;
        Actor(UUID id) { this.id = id; }
        private float fraction(double now) { return (float) Mth.clamp((now - began) / 4, 0, 1); }
        Vec3 position(double now) { return start.lerp(pose.position(), fraction(now)); }
        float body(double now) { return Mth.rotLerp(fraction(now), startYaw, pose.body()); }

        LivingEntity local(ClientLevel level) {
            if (!level.dimension().location().equals(pose.dimension())) return null;
            var entity = level.getEntity(pose.entityId());
            return entity instanceof LivingEntity living && living.getUUID().equals(id) ? living : null;
        }

        LivingEntity remote(ClientLevel level, double now) {
            if (remote == null || remote.level() != level) {
                var data = new FriendlyByteBuf(Unpooled.wrappedBuffer(appearance));
                try {
                    var type = ForgeRegistries.ENTITY_TYPES.getValue(data.readResourceLocation());
                    if (type == EntityType.PLAYER) {
                        var info = Minecraft.getInstance().getConnection().getPlayerInfo(id);
                        if (info == null) return null;
                        remote = new RemotePlayer(level, info.getProfile());
                    } else if (type != null && type.create(level) instanceof LivingEntity living) {
                        remote = living;
                    } else return null;
                    remote.setUUID(id);
                    int count = data.readVarInt();
                    if (count < 0 || count > 255) throw new io.netty.handler.codec.DecoderException("Invalid entity data count: " + count);
                    List<SynchedEntityData.DataValue<?>> values = new ArrayList<>(count);
                    for (int i = 0; i < count; i++)
                        values.add(SynchedEntityData.DataValue.read(data, data.readUnsignedByte()));
                    remote.getEntityData().assignValues(values);
                    for (var slot : EquipmentSlot.values()) remote.setItemSlot(slot, data.readItem());
                } finally { data.release(); }
            }
            var pos = position(now);
            remote.setPos(pos);
            remote.yRotO = pose.yaw();
            remote.setYRot(pose.yaw());
            remote.xRotO = pose.pitch();
            remote.setXRot(pose.pitch());
            remote.yBodyRotO = remote.yBodyRot = body(now);
            remote.yHeadRotO = remote.yHeadRot = pose.head();
            remote.tickCount = (int) now;
            if (walked != (long) now) {
                remote.walkAnimation.update(pose.walk(), 1);
                walked = (long) now;
            }
            return remote;
        }
    }
}
