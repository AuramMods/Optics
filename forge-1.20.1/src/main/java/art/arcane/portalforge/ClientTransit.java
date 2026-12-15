package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalFrame;
import art.arcane.portalforge.api.PortalShips;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class ClientTransit {
    private static final Order order = new Order();
    private static Map<UUID, VesselSync.Slice> slices = Map.of();

    static final class Order {
        private final Map<UUID, Integer> fences = new HashMap<>();
        private long sequence = -1;

        boolean accept(long next) {
            if (next <= sequence) return false;
            sequence = next;
            return true;
        }

        void jump(UUID id, int tick) { fences.put(id, tick); }
        void remove(UUID id) { fences.remove(id); }

        boolean snapshot(UUID id, int tick, Vec3 position, Vec3 previous, VesselSync.Slice slice) {
            var fence = fences.get(id);
            if (fence != null && tick - fence <= 0) return false;
            if (slice != null && position.distanceToSqr(previous) > 4
                && position.distanceToSqr(slice.mapping().world(previous)) < position.distanceToSqr(previous) * .25) return false;
            if (fence != null) fences.put(id, tick);
            return true;
        }
    }

    public static boolean snapshot(UUID id, int tick, Vec3 position, Vec3 previous) {
        return order.snapshot(id, tick, position, previous, slices.get(id));
    }

    static void state(VesselSync.State state) {
        if (order.accept(state.sequence())) slices = state.slices();
    }

    static VesselSync.Slice slice(UUID id) { return slices.get(id); }

    public static boolean replaces(UUID entity) {
        if (slices.isEmpty()) return false;
        var level = Minecraft.getInstance().level;
        if (level == null) return false;
        var dimension = level.dimension().location();
        for (var id : slices.keySet()) {
            var mesh = ShipTracking.mesh(id);
            if (ClientShips.hull(mesh, dimension) == null) continue;
            for (var actor : ClientPortalLiving.actors()) if (actor.id.equals(entity) && mesh.equals(actor.pose.dimension())) return true;
            for (var track : ClientPortalActors.in(mesh)) if (track.current().entity().equals(entity)) return true;
        }
        return false;
    }

    public static boolean active() { return !slices.isEmpty(); }

    public static void untrack(UUID id) {
        order.remove(id);
        ClientShips.untrack(id);
    }

    static void jump(VesselSync.Jump jump) {
        if (!order.accept(jump.sequence())) return;
        var game = Minecraft.getInstance();
        boolean local = game.level != null && jump.world().equals(game.level.dimension().location());
        var remaining = new HashMap<>(slices);
        jump.destinations().forEach((id, frame) -> {
            var cut = remaining.remove(id);
            boolean crossing = cut != null && cut.mapping().equals(jump.mapping());
            if (crossing) remaining.put(id, cut.reverse());
            ClientShips.jump(id, frame);
            if (local && PortalShips.available()) {
                Native.reset(id, frame, jump.tick(), crossing ? jump.mapping() : null);
            }
        });
        slices = Map.copyOf(remaining);
        if (!local) return;
        PortalShips.beginRenderFrame();
        for (int entityId : jump.crew()) {
            var entity = game.level.getEntity(entityId);
            if (entity == null) continue;
            var target = jump.mapping().world(entity.position());
            var view = jump.mapping().worldVector(entity.getLookAngle());
            float yaw = (float) Math.toDegrees(Math.atan2(-view.x, view.z));
            float pitch = (float) Math.toDegrees(-Math.asin(Math.clamp(view.y, -1, 1)));
            entity.lerpTo(target.x, target.y, target.z, yaw, pitch, 0, true);
            entity.moveTo(target.x, target.y, target.z, yaw, pitch);
            entity.setOldPosAndRot();
            entity.setDeltaMovement(jump.mapping().worldVector(entity.getDeltaMovement()));
        }
    }

    static void clear() {
        slices = Map.of();
        order.fences.clear();
        order.sequence = -1;
    }

    private static final class Native {
        static void map(Pose3d pose, PortalFrame mapping) {
            var center = mapping.world(VesselGate.vec(pose.position()));
            pose.position().set(center.x, center.y, center.z);
            pose.orientation().set(mapping.rotation().mul(pose.orientation()));
        }

        static void reset(UUID id, PortalFrame frame, int tick, PortalFrame mapping) {
            var container = SubLevelContainer.getContainer(Minecraft.getInstance().level);
            if (container == null || !(container.getSubLevel(id) instanceof ClientSubLevel ship)) return;
            order.jump(id, tick);
            var pose = ship.logicalPose();
            var target = new Pose3d(pose);
            target.position().set(frame.center().x, frame.center().y, frame.center().z);
            var pivot = frame.pivot().add(Vec3.atLowerCornerOf(ship.getPlot().getCenterBlock()));
            target.rotationPoint().set(pivot.x, pivot.y, pivot.z);
            target.orientation().set(frame.rotation());
            var interpolator = ship.getInterpolator();
            var center = VesselGate.vec(pose.position());
            boolean preserve = mapping != null && mapping.world(center).distanceToSqr(frame.center()) < center.distanceToSqr(frame.center());
            synchronized (interpolator.buffer) {
                var history = java.util.List.copyOf(interpolator.buffer);
                interpolator.buffer.clear();
                if (preserve) {
                    map(pose, mapping);
                    map((Pose3d) ship.lastPose(), mapping);
                    for (var sample : history) {
                        if (sample.gameTick() >= tick) continue;
                        var rebased = new Pose3d(sample.pose());
                        map(rebased, mapping);
                        interpolator.receiveSnapshot(sample.gameTick(), rebased);
                    }
                } else {
                    pose.set(target);
                    ship.updateLastPose();
                }
                interpolator.receiveSnapshot(tick, target);
                for (var sample : history) if (sample.gameTick() > tick) interpolator.buffer.add(sample);
                interpolator.tick(tick);
            }
            ship.forceUpdateBounds();
            ship.renderPose(0);
            ship.renderPose(1);
        }
    }
}
