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
    record Hit(AuthoredPortal entry,AuthoredPortal exit,BlueprintIntersection surface) {}

    static Hit first(PortalStore store,ServerPlayer player,Vec3 start,Vec3 end,double limit) {
        if (store.authored().isEmpty()) return null;
        var recent = player.getPersistentData().getCompound("OpticsArrival");
        var grace = recent.getLong("until") >= player.server.overworld().getGameTime() && recent.hasUUID("exit") ? recent.getUUID("exit") : null;
        Hit best = null;
        var frames = ShipAnchors.server(player.server);
        for (var p : store.authored()) {
            if (OpticsPortals.workshop().carry.holding(player,p.id()) || p.peer()==null || !p.traversal() || p.id().equals(grace) || !p.pose().dimension().equals(player.level().dimension())) continue;
            var b = p.blueprint();
            p = ShipAnchors.sample(p, frames);
            if (p == null) continue;
            var a = p.pose().localPoint(b,start);
            var z = p.pose().localPoint(b,end);
            var hit = BlueprintIntersection.first(b,a,z);
            if (hit == null || hit.fraction() >= limit || !b.planar() && hit.normal().dot(z.subtract(a)) >= 0) continue;
            var exit = store.authored(p.peer());
            if (exit == null) continue;
            if ((p.mount() != null || exit.mount() != null) && !PortalViews.supportsShips(player)) continue;
            exit = ShipAnchors.sample(exit, frames);
            if (exit == null) continue;
            limit=hit.fraction();
            best=new Hit(p,exit,hit);
        }
        return best;
    }

    static void cross(ServerPlayer player, Hit hit,Vec3 oldFeet,Vec3 feet,double halfHeight,double halfWidth) {
        var entry = hit.entry();
        var exit = hit.exit();
        var dest = player.server.getLevel(exit.pose().dimension());
        if (dest == null) return;
        var start = oldFeet.add(0,halfHeight,0);
        var end = feet.add(0,halfHeight,0);
        var point = start.lerp(end,hit.surface().fraction());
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
            if (!fits(exit,projected,n,halfWidth,halfHeight)) return;
            var direction = travel.direction(end.x-start.x,end.y-start.y,end.z-start.z);
            double sign = Math.copySign(1,direction.dot(b.normal));
            arrival.fma(-offset+sign*0.002,b.normal);
        } else {
            // Keep the transverse coordinate of the mapped ray. Find the forward boundary of the actual exit,
            // including sparse islands. A ray through a doorway or between islands has no exit surface.
            var blueprint = exit.blueprint();
            var ray = travel.direction(end.x-start.x,end.y-start.y,end.z-start.z);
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
        if (!canArrive(player,dest,feet,targetFeet)) {
            if (nearFeet == null || !canArrive(player,dest,feet,nearFeet)) return;
            targetFeet = nearFeet;
        }
        if (MinecraftForge.EVENT_BUS.post(new WorkshopPortalEvent.Traverse(player,entry,exit,targetFeet))) {
            player.connection.teleport(oldFeet.x,oldFeet.y,oldFeet.z,player.getYRot(),player.getXRot());
            return;
        }
        var before = player.getDeltaMovement();
        var look = player.getLookAngle();
        var heading = travel.direction(look.x,look.y,look.z);
        var facing = Angles.Look.of(new Vec3d(heading.x,heading.y,heading.z));
        player.teleportTo(dest,targetFeet.x,targetFeet.y,targetFeet.z,Set.of(),facing.yaw(),facing.pitch());
        if (player.serverLevel()!=dest) return;
        var recent = new net.minecraft.nbt.CompoundTag();
        recent.putUUID("exit",exit.id()); recent.putLong("until",player.server.overworld().getGameTime()+4);
        player.getPersistentData().put("OpticsArrival",recent);
        var v = travel.vector(before.x,before.y,before.z);
        player.setDeltaMovement(v.x,v.y,v.z);
        player.connection.send(new ClientboundSetEntityMotionPacket(player));
    }

    private static boolean canArrive(ServerPlayer player, ServerLevel level, Vec3 feet, Vec3 target) {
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
        return level.noCollision(player,box);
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
