package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalMount;
import art.arcane.portalforge.api.PortalShips;
import art.arcane.portalforge.api.PortalSweep;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.mixinterface.entity.entity_sublevel_collision.EntityMovementExtension;
import dev.ryanhcode.sable.mixinterface.entity.entity_sublevel_collision.LivingEntityMovementExtension;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.server.MinecraftServer;

public final class PortalBoarding {
    private static final Map<Entity, Integer> transfers = new WeakHashMap<>();
    private static final Map<MinecraftServer, Predicate<UUID>> backed = new WeakHashMap<>();

    private PortalBoarding() {}

    public static void backedBy(MinecraftServer server, Predicate<UUID> owner) {
        if (owner == null) backed.remove(server);
        else backed.put(server, owner);
    }

    static boolean backed(MinecraftServer server, PortalPair pair) {
        var owner = backed.get(server);
        return owner != null && owner.test(pair.first().id());
    }

    public static boolean cooling(Entity entity) {
        var until = transfers.get(entity);
        return until != null && entity.getServer() != null && entity.getServer().getTickCount() < until;
    }

    public static void protect(Entity entity) {
        transfers.put(entity, entity.getServer().getTickCount() + 5);
    }

    static PortalSweep sweep(ServerLevel level, PortalMount mount, Vec3 start, Vec3 end) {
        var ship = mount == null ? null : PortalShips.get(level, mount.vessel());
        return ship == null ? new PortalSweep(null, null, start, end)
            : new PortalSweep(ship.previous(), ship.current(), start, end);
    }

    public static Vec3 velocity(Entity entity) {
        return PortalShips.available() ? Native.velocity(entity) : entity.getDeltaMovement();
    }

    public static boolean clear(Entity entity, ServerLevel level, AABB box, PortalMount destination) {
        if (box.minY < level.getMinBuildHeight() || box.maxY > level.getMaxBuildHeight()
            || !level.getWorldBorder().isWithinBounds(box) || !level.hasChunksAt(BlockPos.containing(box.minX, box.minY, box.minZ),
            BlockPos.containing(box.maxX, box.maxY, box.maxZ))) return false;
        if (destination != null) {
            if (PortalShips.get(level, destination.vessel()) == null) return false;
            if (entity instanceof ServerPlayer player && player.serverLevel() == level
                && !ShipTracking.ready(player, destination.vessel())) return false;
        }
        if (!level.noCollision(entity, box)) return false;
        for (var hull : PortalShips.intersecting(level, box.inflate(1))) {
            if (collides(level, box, hull)) return false;
        }
        return true;
    }

    private static boolean collides(ServerLevel level, AABB box, PortalShips.Ship hull) {
        var local = ShipBox.local(box.deflate(.0001), hull.current(), Vec3.atLowerCornerOf(hull.origin()));
        var bounds = local.bounds();
        for (var block : BlockPos.betweenClosed(BlockPos.containing(bounds.minX, bounds.minY - 1, bounds.minZ),
            BlockPos.containing(bounds.maxX, bounds.maxY, bounds.maxZ))) {
            var state = level.getBlockState(block);
            if (state.isAir()) continue;
            for (var part : state.getCollisionShape(level, block).toAabbs()) if (local.intersects(part.move(block))) return true;
        }
        return false;
    }

    public static void arrive(Entity entity, Vec3 velocity, PortalMount mount) {
        protect(entity);
        Vec3 inherited = Vec3.ZERO;
        if (PortalShips.available()) {
            var carrier = mount == null ? null : PortalShips.get(entity.level(), mount.vessel());
            if (carrier != null && !collides((ServerLevel) entity.level(), entity.getBoundingBox().move(0, -.15, 0), carrier)) carrier = null;
            inherited = Native.attach(entity, carrier);
            if (entity instanceof ServerPlayer player && PortalViews.supportsShips(player)) {
                ShipTracking.arrival(player, carrier, inherited);
            }
        }
        entity.setDeltaMovement(velocity.subtract(inherited));
        entity.hurtMarked = true;
        entity.fallDistance = 0;
    }

    static void received(Entity player, UUID id, Vec3 inherited, Vec3 anchor) {
        if (!PortalShips.available() || player == null) return;
        Native.receive(player, id, inherited, anchor);
    }

    private static final class Native {
        static void receive(Entity player, UUID id, Vec3 inherited, Vec3 anchor) {
            var carrier = id == null ? null : PortalShips.get(player.level(), id);
            attach(player, carrier);
            if (player instanceof LivingEntityMovementExtension living) living.sable$getInheritedVelocity().set(inherited.x, inherited.y, inherited.z);
            if (id != null && !PortalShips.finalized(player.level(), id) && player instanceof dev.ryanhcode.sable.mixinterface.player_freezing.PlayerFreezeExtension freeze) {
                freeze.sable$freezeTo(id, new org.joml.Vector3d(anchor.x, anchor.y, anchor.z));
            }
        }

        static Vec3 velocity(Entity entity) {
            if (!(entity instanceof LivingEntityMovementExtension living)) return entity.getDeltaMovement();
            var inherited = living.sable$getInheritedVelocity();
            return entity.getDeltaMovement().add(inherited.x, inherited.y, inherited.z);
        }

        static Vec3 attach(Entity entity, PortalShips.Ship ship) {
            if (!(entity instanceof EntityMovementExtension movement)) return Vec3.ZERO;
            var container = SubLevelContainer.getContainer(entity.level());
            var body = ship == null || container == null ? null : container.getSubLevel(ship.id());
            movement.sable$setTrackingSubLevel(body);
            movement.sable$setLastTrackingSubLevelID(body == null ? null : body.getUniqueId());
            if (!(entity instanceof LivingEntityMovementExtension living)) return Vec3.ZERO;
            var inherited = body == null ? Vec3.ZERO : ship.current().velocityAt(entity.position());
            living.sable$getInheritedVelocity().set(inherited.x, inherited.y, inherited.z);
            return inherited;
        }
    }
}
