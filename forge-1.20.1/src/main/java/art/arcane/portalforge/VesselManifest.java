package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalFrame;
import art.arcane.portalforge.api.PortalShips;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.mixinterface.entity.entity_sublevel_collision.LivingEntityMovementExtension;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

final class VesselManifest {
    record Body(ServerSubLevel ship, RigidBodyHandle handle, PortalFrame before, PortalFrame now,
                Vec3 origin, AABB bounds, List<AABB> solids) {
        UUID id() { return ship.getUniqueId(); }

        static Body capture(ServerSubLevel ship, PortalFrame previous) {
            var nativeBody = RigidBodyHandle.of(ship);
            var sample = PortalShips.get(ship.getLevel(), ship.getUniqueId());
            if (nativeBody == null || !nativeBody.isValid() || sample == null) return null;
            var origin = Vec3.atLowerCornerOf(sample.origin());
            var frame = sample.current();
            var bounds = ship.getPlot().getBoundingBox().toAABB().move(origin.scale(-1));
            return new Body(ship, nativeBody, previous == null ? sample.previous() : previous, frame, origin, bounds, new ArrayList<>());
        }

        Body withShape(Body shape) {
            return new Body(ship, handle, before, now, origin, shape.bounds, shape.solids);
        }

        Body load() {
            var negative = origin.scale(-1);
            var area = bounds;
            for (var holder : ship.getPlot().getLoadedChunks()) {
                var chunk = holder.getChunk();
                if (chunk == null) return null;
                int startX = chunk.getPos().getMinBlockX() - (int) origin.x;
                int startZ = chunk.getPos().getMinBlockZ() - (int) origin.z;
                for (int index = 0; index < chunk.getSections().length; index++) {
                    var section = chunk.getSection(index);
                    if (section.hasOnlyAir()) continue;
                    int startY = (chunk.getSectionYFromSectionIndex(index) << 4) - (int) origin.y;
                    for (int row = 0; row < 16; row++) for (int depth = 0; depth < 16; depth++) {
                        int run = -1;
                        for (int column = 0; column <= 16; column++) {
                            if (column < 16 && !section.getBlockState(column, row, depth).isAir()) {
                                if (run < 0) run = column;
                            } else if (run >= 0) {
                                solids.add(new AABB(startX + run, startY + row, startZ + depth,
                                    startX + column, startY + row + 1, startZ + depth + 1));
                                run = -1;
                            }
                        }
                    }
                }
            }
            for (var entity : ship.getLevel().getEntities((Entity) null, bounds.move(origin).inflate(64), PortalContraptions::machinery)) {
                if (Sable.HELPER.getContaining(entity) != ship) continue;
                var part = entity.getBoundingBox().move(negative);
                solids.add(part);
                area = area.minmax(part);
            }
            return solids.isEmpty() ? null : new Body(ship, handle, before, now, origin, area, solids);
        }

        void set(PortalFrame frame, Pose3d last) {
            var position = vector(frame.center());
            var linear = vector(frame.linearPerTick()).mul(20);
            var angular = vector(frame.angularPerTick()).mul(20);
            handle.teleport(position, frame.rotation());
            handle.addLinearAndAngularVelocity(new Vector3d(linear).sub(handle.getLinearVelocity(new Vector3d())),
                new Vector3d(angular).sub(handle.getAngularVelocity(new Vector3d())));
            ship.latestLinearVelocity.set(linear);
            frame.rotation().transformInverse(angular, ship.latestAngularVelocity);
            ((Pose3d) ship.lastPose()).set(last);
            ship.updateBoundingBox();
            ship.forceUpdateGlobalBounds();
        }
    }

    record Move(Body body, PortalFrame destination, PortalFrame mapping, Pose3d previous) implements VesselTransfer.Change {
        Move(Body body, PortalFrame destination, PortalFrame mapping) {
            this(body, destination, mapping, new Pose3d(body.ship.lastPose()));
        }

        public void apply() {
            var last = new Pose3d(previous);
            last.position().set(vector(mapping.world(VesselGate.vec(previous.position()))));
            last.orientation().set(mapping.rotation().mul(previous.orientation()));
            body.set(destination, last);
        }
        public void restore() { body.set(body.now, previous); }
    }

    record Rider(Entity entity, Vec3 position, Vec3 motion, Vec3 inherited, float yaw, float pitch,
                 float head, float fall, PortalFrame mapping) implements VesselTransfer.Change {
        static Rider capture(Entity entity, PortalFrame mapping) {
            var inherited = entity instanceof LivingEntityMovementExtension living ? VesselGate.vec(living.sable$getInheritedVelocity()) : Vec3.ZERO;
            return new Rider(entity, entity.position(), entity.getDeltaMovement(), inherited, entity.getYRot(), entity.getXRot(),
                entity.getYHeadRot(), entity.fallDistance, mapping);
        }

        public void apply() {
            var direction = mapping.worldVector(Vec3.directionFromRotation(pitch, yaw));
            float nextYaw = (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
            float nextPitch = (float) Math.toDegrees(-Math.asin(Math.clamp(direction.y, -1, 1)));
            place(mapping.world(position), mapping.worldVector(motion), mapping.worldVector(inherited), nextYaw, nextPitch, head + nextYaw - yaw);
        }

        public void restore() { place(position, motion, inherited, yaw, pitch, head); }

        private void place(Vec3 feet, Vec3 velocity, Vec3 platform, float facing, float elevation, float heading) {
            PortalBoarding.protect(entity);
            entity.moveTo(feet.x, feet.y, feet.z, facing, elevation);
            entity.setOldPosAndRot();
            entity.setYHeadRot(heading);
            entity.setDeltaMovement(velocity);
            entity.hurtMarked = true;
            entity.fallDistance = fall;
            if (entity instanceof LivingEntityMovementExtension living) living.sable$getInheritedVelocity().set(platform.x, platform.y, platform.z);
        }

        void notifyPlayer() {
            if (!(entity instanceof ServerPlayer player)) return;
            player.connection.teleport(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
            player.connection.send(new ClientboundSetEntityMotionPacket(player));
        }
    }

    static Vector3d vector(Vec3 value) { return new Vector3d(value.x, value.y, value.z); }

    static Set<Entity> crew(ServerLevel level, List<Body> bodies) {
        var passengers = new LinkedHashSet<Entity>();
        var hosts = new HashSet<ServerSubLevel>();
        for (var body : bodies) hosts.add(body.ship);
        for (var body : bodies) {
            var swept = ShipBox.world(body.bounds, body.now).bounds().minmax(ShipBox.world(body.bounds, body.before).bounds()).inflate(4);
            for (var entity : level.getEntities((Entity) null, swept, Entity::isAlive)) {
                var root = entity.getRootVehicle();
                if (!hosts.contains(Sable.HELPER.getTrackingSubLevel(entity)) && !hosts.contains(Sable.HELPER.getContaining(root))
                    && !hosts.contains(Sable.HELPER.getTrackingSubLevel(root))) continue;
                root.getSelfAndPassengers().filter(member -> Sable.HELPER.getContaining(member) == null).forEach(passengers::add);
            }
            for (var seat : level.getEntities((Entity) null, body.bounds.move(body.origin).inflate(4), Entity::isVehicle)) {
                if (Sable.HELPER.getContaining(seat) == body.ship) seat.getIndirectPassengers().forEach(passengers::add);
            }
        }
        return passengers;
    }

    static boolean crewClear(ServerLevel level, VesselGate gate, Set<Entity> crew) {
        for (var entity : crew) {
            if (entity instanceof Mob mob && mob.isLeashed() && !crew.contains(mob.getLeashHolder())) return false;
            var target = gate.mapping().world(entity.position());
            var box = entity.getBoundingBox().move(target.subtract(entity.position()));
            if (!loaded(level, box) || level.getBlockCollisions(entity, box).iterator().hasNext()) return false;
            if (!gate.target().fits(new ShipBox(box.getCenter(), new Vec3(box.getXsize(), box.getYsize(), box.getZsize()).scale(.5),
                new Vec3(1, 0, 0), new Vec3(0, 1, 0), new Vec3(0, 0, 1)))) return false;
        }
        return true;
    }

    static boolean loaded(ServerLevel level, AABB box) {
        return box.minY >= level.getMinBuildHeight() && box.maxY <= level.getMaxBuildHeight()
            && level.getWorldBorder().isWithinBounds(BlockPos.containing(box.minX, box.minY, box.minZ))
            && level.getWorldBorder().isWithinBounds(BlockPos.containing(box.maxX, box.maxY, box.maxZ))
            && level.hasChunksAt(BlockPos.containing(box.minX, box.minY, box.minZ), BlockPos.containing(box.maxX, box.maxY, box.maxZ));
    }

    static boolean clear(ServerLevel level, ShipBox part, Set<UUID> group, Set<Entity> crew) {
        var area = part.bounds();
        if (!loaded(level, area)) return false;
        for (var block : level.getBlockCollisions(null, area)) {
            for (var box : block.toAabbs()) if (part.intersects(box)) return false;
        }
        for (var ship : PortalShips.intersecting(level, area)) if (!group.contains(ship.id())) return false;
        for (var entity : level.getEntities((Entity) null, area, entity -> !entity.isSpectator() && entity.isAlive()
            && (entity instanceof net.minecraft.world.entity.LivingEntity || entity.canBeCollidedWith()))) {
            if (!crew.contains(entity) && part.intersects(entity.getBoundingBox())) return false;
        }
        return true;
    }
}
