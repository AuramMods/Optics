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
            actor.appearanceDirty = true;
        }
        var level = Minecraft.getInstance().level;
        double now = level == null ? 0 : level.getGameTime() + Minecraft.getInstance().getFrameTime();
        boolean interpolate = actor.pose != null && actor.pose.dimension().equals(message.pose().dimension())
            && actor.pose.position().distanceToSqr(message.pose().position()) < 64;
        actor.start = interpolate ? actor.position(now) : message.pose().position();
        actor.startBody = interpolate ? actor.body(now) : message.pose().body();
        actor.startYaw = interpolate ? actor.yaw(now) : message.pose().yaw();
        actor.startHead = interpolate ? actor.head(now) : message.pose().head();
        actor.startPitch = interpolate ? actor.pitch(now) : message.pose().pitch();
        actor.began = now;
        actor.pose = message.pose();
        actors.put(message.id(), actor);
    }

    static final class Actor {
        final UUID id;
        PortalLivingFeed.Pose pose;
        private LivingEntity remote;
        private byte[] appearance;
        private boolean appearanceDirty;
        private final Map<Integer, SynchedEntityData.DataValue<?>> defaults = new HashMap<>();
        private Vec3 start;
        private float startBody, startYaw, startHead, startPitch;
        private double began;
        private long walked = Long.MIN_VALUE;
        Actor(UUID id) { this.id = id; }
        private float fraction(double now) { return (float) Mth.clamp((now - began) / 4, 0, 1); }
        Vec3 position(double now) { return start.lerp(pose.position(), fraction(now)); }
        float body(double now) { return Mth.rotLerp(fraction(now), startBody, pose.body()); }
        float yaw(double now) { return Mth.rotLerp(fraction(now), startYaw, pose.yaw()); }
        float head(double now) { return Mth.rotLerp(fraction(now), startHead, pose.head()); }
        float pitch(double now) { return Mth.lerp(fraction(now), startPitch, pose.pitch()); }

        LivingEntity local(ClientLevel level) {
            if (!level.dimension().location().equals(pose.dimension())) return null;
            var entity = level.getEntity(pose.entityId());
            return entity instanceof LivingEntity living && living.getUUID().equals(id) ? living : null;
        }

        private static <T> SynchedEntityData.DataValue<T> original(LivingEntity entity, SynchedEntityData.DataValue<T> value) {
            var key = value.serializer().createAccessor(value.id());
            return SynchedEntityData.DataValue.create(key, entity.getEntityData().get(key));
        }

        LivingEntity remote(ClientLevel level, double now) {
            if (appearanceDirty || remote == null || remote.level() != level) {
                var data = new FriendlyByteBuf(Unpooled.wrappedBuffer(appearance));
                try {
                    var type = ForgeRegistries.ENTITY_TYPES.getValue(data.readResourceLocation());
                    if (remote == null || remote.level() != level || remote.getType() != type) {
                        var info = type == EntityType.PLAYER ? Minecraft.getInstance().getConnection().getPlayerInfo(id) : null;
                        if (type == null || type == EntityType.PLAYER && info == null) return null;
                        if (!PortalFrameBudget.FRAME.take(PortalFrameBudget.Work.ACTOR, 0)) return null;
                        try {
                            if (info != null) remote = new RemotePlayer(level, info.getProfile());
                            else if (type.create(level) instanceof LivingEntity living) remote = living;
                            else return null;
                        } finally {
                            PortalFrameBudget.FRAME.finish();
                        }
                        remote.setUUID(id);
                        defaults.clear();
                        walked = Long.MIN_VALUE;
                    }
                    int count = data.readVarInt();
                    if (count < 0 || count > 255) throw new io.netty.handler.codec.DecoderException("Invalid entity data count: " + count);
                    List<SynchedEntityData.DataValue<?>> values = new ArrayList<>(count);
                    // Packets are complete non-default metadata snapshots. Restore a field that
                    // disappeared while preserving the model instance and its animation variables.
                    var omitted = new HashSet<>(defaults.keySet());
                    for (int i = 0; i < count; i++) {
                        var value = SynchedEntityData.DataValue.read(data, data.readUnsignedByte());
                        defaults.computeIfAbsent(value.id(), ignored -> original(remote, value));
                        omitted.remove(value.id());
                        values.add(value);
                    }
                    for (int key : omitted) values.add(defaults.remove(key));
                    remote.getEntityData().assignValues(values);
                    for (var slot : EquipmentSlot.values()) remote.setItemSlot(slot, data.readItem());
                    appearanceDirty = false;
                } finally { data.release(); }
            }
            var pos = position(now);
            var last = position(now - 1);
            remote.xOld = remote.xo = last.x;
            remote.yOld = remote.yo = last.y;
            remote.zOld = remote.zo = last.z;
            remote.setPos(pos);
            remote.setDeltaMovement(pos.subtract(last));
            remote.yRotO = yaw(now);
            remote.setYRot(remote.yRotO);
            remote.xRotO = pitch(now);
            remote.setXRot(remote.xRotO);
            remote.yBodyRotO = remote.yBodyRot = body(now);
            remote.yHeadRotO = remote.yHeadRot = head(now);
            remote.tickCount = (int) now;
            if (walked != (long) now) {
                remote.walkAnimation.update(pose.walk(), 1);
                walked = (long) now;
            }
            return remote;
        }
    }
}
