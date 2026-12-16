package art.arcane.portalforge;

import art.arcane.optics.math.Angles;
import art.arcane.optics.math.Vec3d;
import art.arcane.portalforge.api.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import java.util.Set;

final class WorkshopTraversal {
    record Hit(AuthoredPortal entry, AuthoredPortal exit, BlueprintIntersection surface, Vec3 point, Vec3 delta,
               PortalFrame sourceFrame, PortalFrame targetFrame) {}

    static Hit first(PortalStore store,ServerPlayer player,Vec3 start,Vec3 end,double limit,boolean sweep) {
        if (store.authored().isEmpty()) return null;
        var recent = player.getPersistentData().getCompound("OpticsArrival");
        var grace = recent.getLong("until") >= player.server.overworld().getGameTime() && recent.hasUUID("exit") ? recent.getUUID("exit") : null;
        Hit best = null;
        var frames = ShipAnchors.server(player.server);
        for (var p : store.authored()) {
            if ((p.mount() != null) != sweep) continue;
            if (OpticsPortals.workshop().carry.holding(player,p.id()) || p.peer()==null || !p.traversal() || p.id().equals(grace) || !p.pose().dimension().equals(player.level().dimension())) continue;
            var b = p.blueprint();
            p = ShipAnchors.sample(p, frames);
            if (p == null) continue;
            var path = PortalBoarding.sweep(player.serverLevel(), p.mount(), start, end);
            var last = path.at(0);
            for (int step = 1; step <= path.steps(); step++) {
                var next = path.at(step);
                var delta = next.subtract(last);
                var local = p.pose().localPoint(b,last);
                var finish = p.pose().localPoint(b,next);
                var hit = BlueprintIntersection.first(b,local,finish);
                last = next;
                if (hit == null || !b.planar() && hit.normal().dot(finish.subtract(local)) >= 0) continue;
                double fraction = path.fraction(step, hit.fraction());
                if (fraction >= limit) break;
                var exit = store.authored(p.peer());
                if (exit == null || (p.mount() != null || exit.mount() != null) && !PortalViews.supportsShips(player)) break;
                exit = ShipAnchors.sample(exit, frames);
                if (exit == null) break;
                limit = fraction;
                var point = p.pose().worldPoint(b,local.lerp(finish,hit.fraction()));
                var target = exit.mount() == null ? null : frames.resolve(exit.pose().dimension().location(), exit.mount().vessel());
                best = new Hit(p,exit,hit,point,delta,path.current(),target);
                break;
            }
        }
        return best;
    }

    static void cross(ServerPlayer player, Hit hit,Vec3 oldFeet,Vec3 feet,double halfHeight,double halfWidth) {
        var entry = hit.entry();
        var exit = hit.exit();
        var dest = player.server.getLevel(exit.pose().dimension());
        if (dest == null) return;
        var end = feet.add(0,halfHeight,0);
        var point = hit.point();
        var start = point.subtract(hit.delta());
        var in = WorkshopView.endpoint(entry);
        var out = WorkshopView.endpoint(exit);
        var a = PortalPose.of(in,0);
        var b = PortalPose.of(out,0);
        var travel = PortalPose.link(in,a,out,b,a.side(start.x,start.y,start.z)>=0);
        var normal = entry.pose().worldVector(hit.surface().normal());
        if (entry.blueprint().planar() && !fits(entry,point,normal,halfWidth,halfHeight)) return;
        var arrival = travel.point(end.x,end.y,end.z);
        var mappedHit = travel.point(point.x,point.y,point.z);
        Vec3 nearFeet = null;
        if (exit.blueprint().planar()) {
            var n = new Vec3(b.normal.x,b.normal.y,b.normal.z);
            var exitPoint = new Vec3(mappedHit.x,mappedHit.y,mappedHit.z);
            double offset = exitPoint.subtract(exit.pose().center()).dot(n);
            var projected = exitPoint.subtract(n.scale(offset));
            var landing = fitPlanarExit(entry,exit,a,b,projected,n,halfWidth,halfHeight);
            if (landing == null) return;
            arrival.y += landing.y - projected.y;
            var direction = travel.direction(hit.delta().x,hit.delta().y,hit.delta().z);
            double sign = Math.copySign(1,direction.dot(b.normal));
            arrival.fma(-offset+sign*0.002,b.normal);
        } else {
            // Keep the transverse coordinate of the mapped ray. Find the forward boundary of the actual exit,
            // including sparse islands. A ray through a doorway or between islands has no exit surface.
            var blueprint = exit.blueprint();
            var ray = travel.direction(hit.delta().x,hit.delta().y,hit.delta().z);
            var direction = exit.pose().localVector(new Vec3(ray.x,ray.y,ray.z));
            var localHit = exit.pose().localPoint(blueprint,new Vec3(mappedHit.x,mappedHit.y,mappedHit.z));
            double span = localHit.distanceTo(blueprint.localCenter()) + (blueprint.ellipsoid() == null
                ? new Vec3(blueprint.markers().sizeX(),blueprint.markers().sizeY(),blueprint.markers().sizeZ()).length()
                : blueprint.ellipsoid().extents().length()) + 1;
            var ahead = localHit.add(direction.scale(span));
            var behind = localHit.subtract(direction.scale(span));
            var hitExit = BlueprintIntersection.first(blueprint,ahead,behind);
            if (hitExit == null) return;
            var boundary = exit.pose().worldPoint(blueprint,ahead.lerp(behind,hitExit.fraction()));
            // If the forward face is buried (e.g. a volume resting on the ground), enter
            // through the near boundary on this same ray. Retain the remaining movement.
            var nearHit = BlueprintIntersection.first(blueprint,behind,ahead);
            if (nearHit != null) {
                var near = exit.pose().worldPoint(blueprint,behind.lerp(ahead,nearHit.fraction()));
                nearFeet = near.add(arrival.x-mappedHit.x,arrival.y-mappedHit.y-halfHeight,arrival.z-mappedHit.z);
            }
            arrival.add(boundary.x-mappedHit.x,boundary.y-mappedHit.y,boundary.z-mappedHit.z).fma(0.002,ray);
        }
        var targetFeet = new Vec3(arrival.x,arrival.y-halfHeight,arrival.z);
        if (!canArrive(player,dest,feet,targetFeet,exit.mount())) {
            if (nearFeet == null || !canArrive(player,dest,feet,nearFeet,exit.mount())) {
                player.connection.teleport(oldFeet.x, oldFeet.y, oldFeet.z, player.getYRot(), player.getXRot());
                return;
            }
            targetFeet = nearFeet;
        }
        if (MinecraftForge.EVENT_BUS.post(new WorkshopPortalEvent.Traverse(player,entry,exit,targetFeet))) {
            player.connection.teleport(oldFeet.x,oldFeet.y,oldFeet.z,player.getYRot(),player.getXRot());
            return;
        }
        var before = PortalBoarding.velocity(player);
        var look = player.getLookAngle();
        var heading = travel.direction(look.x,look.y,look.z);
        var facing = Angles.Look.of(new Vec3d(heading.x,heading.y,heading.z));
        player.teleportTo(dest,targetFeet.x,targetFeet.y,targetFeet.z,Set.of(),facing.yaw(),facing.pitch());
        if (player.serverLevel()!=dest) return;
        var recent = new net.minecraft.nbt.CompoundTag();
        recent.putUUID("exit",exit.id()); recent.putLong("until",player.server.overworld().getGameTime()+4);
        player.getPersistentData().put("OpticsArrival",recent);
        PortalBoarding.arrive(player, travel.velocity(end,before,hit.sourceFrame(),hit.targetFrame()), exit.mount());
        player.connection.send(new ClientboundSetEntityMotionPacket(player));
    }

    private static boolean canArrive(ServerPlayer player, ServerLevel level, Vec3 feet, Vec3 target, PortalMount mount) {
        var box = player.getBoundingBox().move(target.subtract(feet));
        if (box.minY < level.getMinBuildHeight() || box.maxY > level.getMaxBuildHeight()
            || !level.isInWorldBounds(BlockPos.containing(target)) || !level.getWorldBorder().isWithinBounds(box)) return false;
        // Movement can precede the camera's view demand after a return or when entering backwards.
        // Resolve only the chunks touched by the arriving player before evaluating collisions.
        int x0 = SectionPos.blockToSectionCoord(box.minX);
        int z0 = SectionPos.blockToSectionCoord(box.minZ);
        int x1 = SectionPos.blockToSectionCoord(Math.nextDown(box.maxX));
        int z1 = SectionPos.blockToSectionCoord(Math.nextDown(box.maxZ));
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) level.getChunk(x,z);
        return PortalBoarding.clear(player, level, box, mount);
    }

    static Vec3 fitPlanarExit(AuthoredPortal entry, AuthoredPortal exit, PortalPose source, PortalPose target,
                              Vec3 projected, Vec3 normal, double halfWidth, double halfHeight) {
        if (entry.blueprint().planar() && entry.blueprint().shape() == PortalBlueprint.Shape.CUBIC
            && exit.blueprint().shape() == PortalBlueprint.Shape.CUBIC && source.halfHeight != target.halfHeight
            && source.up.y > 1 - 1e-12 && target.up.y > 1 - 1e-12) {
            double from = source.halfHeight - halfHeight;
            double to = target.halfHeight - halfHeight;
            if (to < 0) return null;
            double fraction = from <= 0 ? -1 : Math.max(-1, Math.min(1, (projected.y - target.center.y) / from));
            projected = new Vec3(projected.x, target.center.y + fraction * to, projected.z);
        }
        return fits(exit, projected, normal, halfWidth, halfHeight) ? projected : null;
    }

    private static boolean fits(AuthoredPortal p,Vec3 center,Vec3 normal,double hw,double hh) {
        var bp = p.blueprint();
        for (int i=0;i<8;i++) {
            var offset = new Vec3((i&1)==0 ? -hw : hw,(i&2)==0 ? -hh : hh,(i&4)==0 ? -hw : hw).scale(0.99999);
            var onPlane = center.add(offset.subtract(normal.scale(offset.dot(normal))));
            var a = p.pose().localPoint(bp,onPlane.add(normal.scale(0.01)));
            var b = p.pose().localPoint(bp,onPlane.subtract(normal.scale(0.01)));
            if (BlueprintIntersection.first(bp,a,b)==null) return false;
        }
        return true;
    }
}
