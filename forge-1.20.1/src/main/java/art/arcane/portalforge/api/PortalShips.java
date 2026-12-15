package art.arcane.portalforge.api;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.fml.ModList;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class PortalShips {
    private PortalShips() {}

    public record Ship(UUID id, BlockPos origin, PortalFrame previous, PortalFrame current) {
        public BlockPos storage(BlockPos local) { return origin.offset(local); }
        public BlockPos local(BlockPos storage) { return storage.subtract(origin); }
        public Vec3 storage(Vec3 local) { return local.add(Vec3.atLowerCornerOf(origin)); }
        public Vec3 local(Vec3 storage) { return storage.subtract(Vec3.atLowerCornerOf(origin)); }
        public PortalMount mount(BlockPos storage) { return new PortalMount(id, local(storage)); }
    }

    public static boolean available() {
        return ModList.get() != null && ModList.get().isLoaded("sable");
    }

    public static Ship get(Level level, UUID id) {
        return available() ? Bridge.get(level, id) : null;
    }

    public static Ship containing(Level level, BlockPos storage) {
        return available() ? Bridge.containing(level, storage) : null;
    }

    public static Vec3 hitPoint(Level level, net.minecraft.world.phys.BlockHitResult hit, float partialTick) {
        var ship = containing(level, hit.getBlockPos());
        if (ship == null) return hit.getLocation();
        var frame = level.isClientSide ? render(level, ship.id(), partialTick) : ship.current();
        return frame == null ? hit.getLocation() : frame.world(ship.local(hit.getLocation()));
    }

    public static boolean inStorage(Level level, BlockPos pos) {
        return available() && Bridge.inStorage(level, pos);
    }

    public static List<Ship> intersecting(Level level, AABB bounds) {
        return available() ? Bridge.intersecting(level, bounds) : List.of();
    }

    public static boolean tracking(ServerPlayer player, UUID id) {
        return available() && Bridge.tracking(player, id);
    }

    public static PortalFrame render(Level level, UUID id, float partialTick) {
        return available() && level.isClientSide ? Client.render(level, id, partialTick) : null;
    }

    public static void beginRenderFrame() {
        if (available()) Client.frames.clear();
    }

    public static boolean finalized(Level level, UUID id) {
        return available() && level.isClientSide && Client.finalized(level, id);
    }

    private static final class Client {
        static boolean finalized(Level level, UUID id) {
            var container = SubLevelContainer.getContainer(level);
            return container != null && container.getSubLevel(id) instanceof dev.ryanhcode.sable.sublevel.ClientSubLevel ship
                && ship.isFinalized() && !ship.isRemoved() && !ship.getPlot().getLoadedChunks().isEmpty();
        }

        private static final java.util.Map<UUID, PortalFrame> frames = new java.util.HashMap<>();

        static PortalFrame render(Level level, UUID id, float partialTick) {
            return frames.computeIfAbsent(id, ignored -> sample(level, id, partialTick));
        }

        static PortalFrame sample(Level level, UUID id, float partialTick) {
            var container = SubLevelContainer.getContainer(level);
            if (container == null || !(container.getSubLevel(id) instanceof dev.ryanhcode.sable.sublevel.ClientSubLevel ship)
                || ship.isRemoved()) return null;
            return Bridge.frame(ship, ship.renderPose(partialTick), ship.getPlot().getCenterBlock());
        }
    }

    private static final class Bridge {
        static Vec3 vec(Vector3dc vector) {
            return new Vec3(vector.x(), vector.y(), vector.z());
        }

        static PortalFrame frame(SubLevel ship, Pose3dc pose, BlockPos origin) {
            if (!pose.scale().equals(1, 1, 1)) return null;
            var pivot = vec(pose.rotationPoint()).subtract(Vec3.atLowerCornerOf(origin));
            var linear = ship instanceof ServerSubLevel server ? vec(server.latestLinearVelocity).scale(.05) : Vec3.ZERO;
            var angular = ship instanceof ServerSubLevel server ? vec(server.logicalPose().orientation()
                .transform(server.latestAngularVelocity, new org.joml.Vector3d())).scale(.05) : Vec3.ZERO;
            if (ship instanceof ServerSubLevel server && pose == ship.logicalPose()) {
                var handle = dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle.of(server);
                if (handle != null && handle.isValid()) {
                    linear = vec(handle.getLinearVelocity(new org.joml.Vector3d())).scale(.05);
                    angular = vec(handle.getAngularVelocity(new org.joml.Vector3d())).scale(.05);
                }
            }
            return new PortalFrame(vec(pose.position()), pose.orientation(), pivot, linear, angular);
        }

        static Ship snapshot(SubLevel ship) {
            if (ship == null || ship.isRemoved()) return null;
            var origin = ship.getPlot().getCenterBlock();
            var previous = frame(ship, ship.lastPose(), origin);
            var current = frame(ship, ship.logicalPose(), origin);
            return previous == null || current == null ? null : new Ship(ship.getUniqueId(), origin, previous, current);
        }

        static Ship get(Level level, UUID id) {
            var container = SubLevelContainer.getContainer(level);
            return container == null ? null : snapshot(container.getSubLevel(id));
        }

        static boolean inStorage(Level level, BlockPos pos) {
            var container = SubLevelContainer.getContainer(level);
            return container != null && container.inBounds(pos);
        }

        static Ship containing(Level level, BlockPos pos) {
            var container = SubLevelContainer.getContainer(level);
            if (container == null || !container.inBounds(pos)) return null;
            var plot = container.getPlot(pos.getX() >> 4, pos.getZ() >> 4);
            return plot == null ? null : snapshot(plot.getSubLevel());
        }

        static boolean tracking(ServerPlayer player, UUID id) {
            var container = SubLevelContainer.getContainer(player.serverLevel());
            return container != null && container.getSubLevel(id) instanceof ServerSubLevel server
                && !server.isRemoved() && server.getTrackingPlayers().contains(player.getUUID());
        }

        static List<Ship> intersecting(Level level, AABB bounds) {
            var container = SubLevelContainer.getContainer(level);
            if (container == null) return List.of();
            var ships = new ArrayList<Ship>();
            for (var ship : container.queryIntersecting(new BoundingBox3d(bounds))) {
                var sample = snapshot(ship);
                if (sample != null) ships.add(sample);
            }
            return ships;
        }
    }
}
