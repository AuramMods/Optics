package art.arcane.portalforge.api;

import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4x3d;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

public record PortalFrame(Vec3 center, double qx, double qy, double qz, double qw, Vec3 pivot,
                          Vec3 linearPerTick, Vec3 angularPerTick) {
    public PortalFrame {
        double norm = Math.sqrt(qx * qx + qy * qy + qz * qz + qw * qw);
        if (!Double.isFinite(norm) || norm < 1e-12 || !Double.isFinite(center.lengthSqr())
            || !Double.isFinite(pivot.lengthSqr()) || !Double.isFinite(linearPerTick.lengthSqr())
            || !Double.isFinite(angularPerTick.lengthSqr())) throw new IllegalArgumentException("Invalid ship frame");
        if (Math.abs(norm - 1) > 1e-14) {
            qx /= norm;
            qy /= norm;
            qz /= norm;
            qw /= norm;
        }
    }

    public PortalFrame(Vec3 center, Quaterniondc rotation, Vec3 pivot, Vec3 linearPerTick, Vec3 angularPerTick) {
        this(center, rotation.x(), rotation.y(), rotation.z(), rotation.w(), pivot, linearPerTick, angularPerTick);
    }

    public Quaterniond rotation() {
        return new Quaterniond(qx, qy, qz, qw);
    }

    public Vec3 worldVector(Vec3 local) {
        var vector = rotation().transform(new Vector3d(local.x, local.y, local.z));
        return new Vec3(vector.x, vector.y, vector.z);
    }

    public Vec3 localVector(Vec3 world) {
        var vector = rotation().transformInverse(new Vector3d(world.x, world.y, world.z));
        return new Vec3(vector.x, vector.y, vector.z);
    }

    public Vec3 world(Vec3 local) {
        return center.add(worldVector(local.subtract(pivot)));
    }

    public Vec3 local(Vec3 world) {
        return pivot.add(localVector(world.subtract(center)));
    }

    public Vec3 velocityAt(Vec3 world) {
        return linearPerTick.add(angularPerTick.cross(world.subtract(center)));
    }

    public WorkshopPose world(WorkshopPose local) {
        return WorkshopPose.of(local.dimension(), world(local.center()), rotation().mul(local.rotation()));
    }

    public Matrix4x3d matrix() {
        return new Matrix4x3d().translation(center.x, center.y, center.z).rotate(rotation())
            .translate(-pivot.x, -pivot.y, -pivot.z);
    }

    public PortalFrame interpolate(PortalFrame next, double progress) {
        if (progress <= 0) return this;
        if (progress >= 1) return next;
        var rotation = rotation().slerp(next.rotation(), progress);
        return new PortalFrame(center.lerp(next.center, progress), rotation, pivot.lerp(next.pivot, progress),
            linearPerTick.lerp(next.linearPerTick, progress), angularPerTick.lerp(next.angularPerTick, progress));
    }
}
