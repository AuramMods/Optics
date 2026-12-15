package art.arcane.portalforge;

import art.arcane.portalforge.api.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.Vec3;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Bridges workshop objects to the same scene streaming, masks and lighting as API-created portals. */
record WorkshopView(AuthoredPortal portal, MirrorSurface facet) {
    WorkshopView(AuthoredPortal portal) { this(portal,null); }

    boolean inactive() {
        return switch (portal.kind()) {
            case MIRROR -> false;
            case VIEWER -> portal.camera() == null;
            case PORTAL -> portal.peer() == null;
        };
    }

    static PortalViews.Root root(AuthoredPortal p, PortalStore store) {
        var source = endpoint(p);
        PortalPair.End target = source;
        if (p.peer() != null && store.authored(p.peer()) != null) target = endpoint(store.authored(p.peer()));
        else if (p.camera() != null) {
            var cam = p.camera();
            UUID id = UUID.nameUUIDFromBytes(("workshop-camera:" + p.id()).getBytes(StandardCharsets.UTF_8));
            target = at(id, cam.dimension().location(),cam.center(),cam.yaw(),cam.pitch(),0,1,1);
        }
        return root(p,source,target);
    }

    static PortalViews.Root root(AuthoredPortal p, PortalPair.End source, PortalPair.End target) {
        var bp = p.blueprint();
        VolumePortal volume = bp.planar() ? null : new VolumePortal(p.id(), bp.markers(), target.opening().dimension(),
            target.opening().origin(), Rotation.NONE, false);
        return new PortalViews.Root(source,target,p.edge().isWispy(),volume,new WorkshopView(p));
    }

    static PortalPair.End endpoint(AuthoredPortal p) {
        var b = p.blueprint();
        var m = b.markers();
        var front = b.front();
        int width = front.getAxis() == Direction.Axis.X ? m.sizeZ() : m.sizeX();
        int height = front.getAxis() == Direction.Axis.Y ? m.sizeZ() : m.sizeY();
        return endpoint(p.id(),p.pose(),front,width,height).mounted(p.mount());
    }

    static PortalPair.End endpoint(UUID id,WorkshopPose pose,Direction front,int width,int height) {
        double yaw = front.getAxis().isHorizontal() ? Math.toRadians(front.toYRot()) : 0;
        var q = pose.rotation().rotateYXZ(-yaw,Math.toRadians(-90 * front.getStepY()),0);
        var angles = q.getEulerAnglesYXZ(new org.joml.Vector3d());
        return at(id,pose.dimension().location(),pose.center(),(float)-Math.toDegrees(angles.y),
            (float)Math.toDegrees(angles.x),(float)-Math.toDegrees(angles.z),width,height);
    }

    static PortalPair.End movedEnd(PortalPair.End end,WorkshopPose reference,WorkshopPose live) {
        var p=PortalPose.of(end,0);
        var center=new Vec3(p.center.x,p.center.y,p.center.z);
        var shifted=live.center().add(live.worldVector(reference.localVector(center.subtract(reference.center()))));
        var rotation=live.rotation().mul(reference.rotation().conjugate()).mul(p.rotation.getNormalizedRotation(new org.joml.Quaterniond()));
        var e=rotation.getEulerAnglesYXZ(new org.joml.Vector3d());
        return at(end.id(),live.dimension().location(),shifted,(float)-Math.toDegrees(e.y),(float)Math.toDegrees(e.x),
            (float)-Math.toDegrees(e.z),end.opening().width(),end.opening().height());
    }

    static PortalPair.End at(UUID id, ResourceLocation dim, Vec3 center,float yaw,float pitch,float roll,int w,int h) {
        var pos = BlockPos.containing(center.x - w*0.5,center.y - h*0.5,center.z - 0.5);
        var opening = new PortalPair.Opening(dim,pos,Direction.SOUTH,w,h);
        var pose = new PortalPlacement(center.x-pos.getX()-w*0.5,center.y-pos.getY()-h*0.5,center.z-pos.getZ()-0.5,yaw,pitch,roll);
        return new PortalPair.End(id,opening,PortalMotion.hold(pose));
    }
}
