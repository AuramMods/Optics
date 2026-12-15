package art.arcane.portalforge;

import art.arcane.optics.math.Angles;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.shape.PlaneShape;
import art.arcane.portalforge.api.PortalTraverseEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import org.joml.Vector3d;

import java.util.Set;

/** Applies the same transform the renderer uses to approved vanilla player movement. */
public final class PortalTraversal {
    private static final double PLANE_EPSILON = 1e-4;
    private record Position(net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> level, Vec3 feet) {}
    private static final java.util.Map<ServerPlayer, Position> previous = new java.util.WeakHashMap<>();

    private PortalTraversal() {}

    public static void afterMove(ServerPlayer player, Vec3 start) {
        if (!player.position().equals(start)) cross(player, start, false);
    }

    static void tick(net.minecraft.server.MinecraftServer server) {
        var store = PortalStore.get(server);
        if (!store.hasMounts()) {
            previous.clear();
            return;
        }
        for (var player : server.getPlayerList().getPlayers()) {
            var last = previous.get(player);
            if (last != null && last.level() == player.level().dimension() && last.feet().distanceToSqr(player.position()) < 1024)
                cross(player, last.feet(), true);
            previous.put(player, new Position(player.level().dimension(), player.position()));
        }
    }

    private static void cross(ServerPlayer player, Vec3 start, boolean sweep) {
        Vec3 end = player.position();
        if (PortalBoarding.cooling(player) || player.isPassenger() || player.isSleeping() || !player.isAlive()
            || player.isChangingDimension() || player.getCamera() != player) return;

        var level = player.serverLevel();
        var server = level.getServer();
        var store = PortalStore.get(server);
        if (store.pairCount() == 0 && !store.hasAuthored()) return;

        var bounds = player.getBoundingBox();
        double halfHeight = bounds.getYsize() * 0.5;
        double halfWidth = bounds.getXsize() * 0.5;
        var centerOffset = new Vec3d(0, halfHeight, 0);
        var oldCenter = vector(start).add(centerOffset);
        var newCenter = vector(end).add(centerOffset);
        var incoming = PortalBoarding.velocity(player);
        var velocity = vector(incoming);
        var look = vector(player.getLookAngle());
        double time = PortalStore.time(server);
        var hit = store.firstCrossing(player, time, oldCenter, newCenter, velocity, look, false, sweep);
        var authored = WorkshopTraversal.first(store,player,start.add(0,halfHeight,0),end.add(0,halfHeight,0),
            hit == null ? Double.POSITIVE_INFINITY : hit.crossing().fraction(), sweep);
        if (authored != null) {
            WorkshopTraversal.cross(player,authored,start,end,halfHeight,halfWidth);
            return;
        }
        if (hit == null) return;
        var crossing = hit.crossing();
        var entry = hit.pose();
        if (!fits(crossing.portal().planeShape(), crossing.column(), crossing.row(), entry, halfWidth, halfHeight)) return;
        var exitEnd = ShipAnchors.sample(hit.pair().target(hit.endpoint().id()), ShipAnchors.server(server));
        if (exitEnd == null) return;
        var exit = store.registry().get(exitEnd.id());
        var target = server.getLevel(ResourceKey.create(Registries.DIMENSION, exitEnd.opening().dimension()));
        if (target == null) return;

        boolean front = crossing.crossing().frontSide();
        var exitPose = PortalPose.of(exitEnd, time);
        var travel = PortalPose.link(hit.endpoint(), entry, exitEnd, exitPose, front);
        var exitNormal = new Vector3d(travel.clipNormal()).negate();
        var entryHit = entry.place().transformPosition(new Vector3d(crossing.point().x(), crossing.point().y(), crossing.point().z()));
        var exitHit = exitPose.unplace().transformPosition(travel.transform().transformPosition(entryHit));
        double[] cell = new double[2];
        exit.cellCoordinates(exitHit.x, exitHit.y, exitHit.z, cell);
        var center = travel.point(newCenter.x(), newCenter.y(), newCenter.z());
        double clearance = Math.max(0, PLANE_EPSILON - new Vector3d(center).sub(exitPose.center).dot(exitNormal));
        var feet = center.fma(clearance, exitNormal).sub(0, halfHeight, 0);
        var arrival = bounds.move(feet.x - end.x, feet.y - end.y, feet.z - end.z);
        if (!fits(exit.planeShape(), cell[0], cell[1], exitPose, halfWidth, halfHeight)
            || !target.isInWorldBounds(BlockPos.containing(feet.x, feet.y, feet.z))
            || !PortalBoarding.clear(player, target, arrival, exitEnd.opening().mount())) {
            player.connection.teleport(start.x, start.y, start.z, player.getYRot(), player.getXRot());
            return;
        }

        var heading = travel.direction(look.x(), look.y(), look.z());
        var orientation = Angles.Look.of(new Vec3d(heading.x, heading.y, heading.z));
        var event = new PortalTraverseEvent(player, PortalServiceImpl.info(hit.pair()),
            PortalServiceImpl.info(hit.endpoint()), PortalServiceImpl.info(exitEnd), target.dimension(),
            new Vec3(feet.x, feet.y, feet.z), orientation.yaw(), orientation.pitch());
        if (MinecraftForge.EVENT_BUS.post(event)) {
            player.connection.teleport(start.x, start.y, start.z, player.getYRot(), player.getXRot());
            return;
        }
        player.teleportTo(target, feet.x, feet.y, feet.z, Set.of(), orientation.yaw(), orientation.pitch());
        if (player.serverLevel() != target) return; // A Forge dimension travel listener declined the move.
        var motion = travel.velocity(end.add(0, halfHeight, 0), incoming, hit.endpoint().frame(), exitEnd.frame());
        PortalBoarding.arrive(player, motion, exitEnd.opening().mount());
        player.connection.send(new ClientboundSetEntityMotionPacket(player));
    }

    /** Tests the player's box, projected onto the opening's axes, against the shape in cell coordinates. */
    private static boolean fits(PlaneShape plane, double column, double row, PortalPose pose, double halfWidth,
                                double halfHeight) {
        var t = pose.tangent;
        var u = pose.up;
        double extentU = (Math.abs(t.x) + Math.abs(t.z)) * halfWidth + Math.abs(t.y) * halfHeight;
        double extentV = (Math.abs(u.x) + Math.abs(u.z)) * halfWidth + Math.abs(u.y) * halfHeight;
        double left = column - extentU + PLANE_EPSILON;
        double right = column + extentU - PLANE_EPSILON;
        double bottom = row - extentV + PLANE_EPSILON;
        double top = row + extentV - PLANE_EPSILON;
        return plane.contains(left, bottom) && plane.contains(left, top)
            && plane.contains(right, bottom) && plane.contains(right, top);
    }

    private static Vec3d vector(Vec3 vector) {
        return new Vec3d(vector.x, vector.y, vector.z);
    }
}
