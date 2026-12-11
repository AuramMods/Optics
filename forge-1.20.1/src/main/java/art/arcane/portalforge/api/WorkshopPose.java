package art.arcane.portalforge.api;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.Objects;

/** Absolute pose of the blueprint's fitted center. The quaternion rotates marker-local axes into world axes. */
public record WorkshopPose(ResourceKey<Level> dimension, Vec3 center, double x, double y, double z, double w) {
    public WorkshopPose {
        Objects.requireNonNull(dimension);
        if (!Double.isFinite(center.x) || !Double.isFinite(center.y) || !Double.isFinite(center.z))
            throw new IllegalArgumentException("Invalid portal position.");
        double norm = Math.sqrt(x*x + y*y + z*z + w*w);
        if (!Double.isFinite(norm) || norm < 1e-12) throw new IllegalArgumentException("Invalid portal rotation.");
        if (Math.abs(norm-1) > 1e-14) { x/=norm; y/=norm; z/=norm; w/=norm; }
    }

    public static WorkshopPose atMarkers(PortalBlueprint b) {
        return new WorkshopPose(b.markers().dimension(),Vec3.atLowerCornerOf(b.markers().origin()).add(b.localCenter()),0,0,0,1);
    }

    public static WorkshopPose of(ResourceKey<Level> dimension,Vec3 center,Quaterniond rotation) {
        return new WorkshopPose(dimension,center,rotation.x,rotation.y,rotation.z,rotation.w);
    }

    public Quaterniond rotation() { return new Quaterniond(x,y,z,w); }

    public Vec3 worldVector(Vec3 local) {
        var r = rotation().transform(new Vector3d(local.x,local.y,local.z));
        return new Vec3(r.x,r.y,r.z);
    }

    public Vec3 localVector(Vec3 world) {
        var r = rotation().transformInverse(new Vector3d(world.x,world.y,world.z));
        return new Vec3(r.x,r.y,r.z);
    }

    public Vec3 localPoint(PortalBlueprint b, Vec3 world) { return b.localCenter().add(localVector(world.subtract(center))); }
    public Vec3 worldPoint(PortalBlueprint b, Vec3 local) { return center.add(worldVector(local.subtract(b.localCenter()))); }
}
