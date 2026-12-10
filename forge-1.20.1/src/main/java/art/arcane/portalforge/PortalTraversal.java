package art.arcane.portalforge;

import art.arcane.optics.math.Angles;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.shape.PlaneShape;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.Set;

/** Applies the same affine transform the renderer uses to approved vanilla player movement. */
public final class PortalTraversal {
    private static final double PLANE_EPSILON = 1e-4;

    private PortalTraversal() {}

    public static void afterMove(ServerPlayer player, Vec3 start) {
        Vec3 end = player.position();
        if ((end.x == start.x && end.z == start.z) || player.isPassenger() || player.isSleeping()
            || player.isChangingDimension() || player.getCamera() != player) return;

        var level = player.serverLevel();
        var server = level.getServer();
        var store = PortalStore.get(server);
        if (store.pairCount() == 0) return;

        var bounds = player.getBoundingBox();
        double halfHeight = bounds.getYsize() * 0.5;
        double halfWidth = bounds.getXsize() * 0.5;
        var centerOffset = new Vec3d(0, halfHeight, 0);
        var oldCenter = vector(start).add(centerOffset);
        var newCenter = vector(end).add(centerOffset);
        var velocity = vector(player.getDeltaMovement());
        var look = vector(player.getLookAngle());
        var hit = store.registry().firstCrossing(level.dimension().location(), oldCenter, newCenter, velocity, look);
        if (hit == null || !fits(hit.portal().planeShape(), hit.column(), hit.row(), halfWidth, halfHeight)) return;
        var link = store.link(hit.portal().id());
        var exit = store.registry().get(link.target().id());
        var target = server.getLevel(ResourceKey.create(Registries.DIMENSION, link.target().opening().dimension()));
        if (target == null) return;

        boolean front = hit.crossing().frontSide();
        var toward = hit.portal().toward(exit, front);
        var exitNormal = exit.frame().getNormal().toVector().multiply(front ? -1 : 1);
        var exitHit = toward.point(hit.point());
        double[] cell = new double[2];
        exit.cellCoordinates(exitHit.x(), exitHit.y(), exitHit.z(), cell);
        var center = toward.point(newCenter);
        double clearance = Math.max(0, PLANE_EPSILON - center.subtract(exit.origin()).dot(exitNormal));
        var feet = center.add(exitNormal.multiply(clearance)).subtract(centerOffset);
        var arrival = bounds.move(feet.x() - end.x, feet.y() - end.y, feet.z() - end.z);
        if (!fits(exit.planeShape(), cell[0], cell[1], halfWidth, halfHeight)
            || !target.isInWorldBounds(BlockPos.containing(feet.x(), feet.y(), feet.z()))
            || !target.getWorldBorder().isWithinBounds(arrival) || !target.noCollision(player, arrival)) {
            player.connection.teleport(start.x, start.y, start.z, player.getYRot(), player.getXRot());
            return;
        }

        var orientation = Angles.Look.of(toward.direction(look));
        player.teleportTo(target, feet.x(), feet.y(), feet.z(), Set.of(), orientation.yaw(), orientation.pitch());
        if (player.serverLevel() != target) return; // A Forge dimension travel listener declined the move.
        var motion = toward.vector(velocity);
        player.setDeltaMovement(motion.x(), motion.y(), motion.z());
        player.connection.send(new ClientboundSetEntityMotionPacket(player));
    }

    private static boolean fits(PlaneShape plane, double column, double row, double halfWidth, double halfHeight) {
        double left = column - halfWidth + PLANE_EPSILON;
        double right = column + halfWidth - PLANE_EPSILON;
        double bottom = row - halfHeight + PLANE_EPSILON;
        double top = row + halfHeight - PLANE_EPSILON;
        return plane.contains(left, bottom) && plane.contains(left, top)
            && plane.contains(right, bottom) && plane.contains(right, top);
    }

    private static Vec3d vector(Vec3 vector) {
        return new Vec3d(vector.x, vector.y, vector.z);
    }
}
