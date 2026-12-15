package art.arcane.portalforge;

import art.arcane.optics.frame.Similarity;
import art.arcane.optics.math.Vec3d;
import art.arcane.portalforge.api.PortalPlacement;
import art.arcane.portalforge.api.PortalFrame;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Matrix4x3d;
import org.joml.Vector3d;

/**
 * The live position and orientation of one endpoint. The aperture mask, the destination camera, nested views and
 * server traversal all read endpoint geometry from here, so a placement changes every consumer at once.
 *
 * <p>{@code tangent} and {@code up} are the opening's U and V axes as the aperture shader and shape textures use
 * them. The unplaced tangent is +X for north and south openings and +Z for east and west ones.
 */
final class PortalPose {
    private static final Vector3d UP = new Vector3d(0, 1, 0);

    final Vector3d anchorCenter;
    final Vector3d center;
    final Vector3d tangent;
    final Vector3d up;
    final Vector3d normal;
    final double halfWidth;
    final double halfHeight;
    final Matrix3d rotation;
    final boolean placed;

    private PortalPose(Vector3d anchorCenter, Vector3d anchorTangent, Vector3d anchorNormal, double halfWidth,
                       double halfHeight, PortalPlacement placement) {
        this.anchorCenter = anchorCenter;
        this.halfWidth = halfWidth;
        this.halfHeight = halfHeight;
        placed = !placement.isIdentity();
        rotation = rotation(anchorNormal, placement);
        center = new Vector3d(anchorCenter).add(placement.x(), placement.y(), placement.z());
        tangent = rotation.transform(new Vector3d(anchorTangent));
        up = rotation.transform(new Vector3d(UP));
        normal = rotation.transform(new Vector3d(anchorNormal));
    }

    static PortalPose of(PortalPair.End end, double tick) {
        return of(end, tick, end.frame());
    }

    private PortalPose(PortalPose local, PortalFrame frame) {
        anchorCenter = local.anchorCenter;
        halfWidth = local.halfWidth;
        halfHeight = local.halfHeight;
        placed = true;
        var orientation = frame.rotation();
        rotation = new Matrix3d().rotation(orientation).mul(local.rotation);
        center = frame.matrix().transformPosition(new Vector3d(local.center));
        tangent = orientation.transform(new Vector3d(local.tangent));
        up = orientation.transform(new Vector3d(local.up));
        normal = orientation.transform(new Vector3d(local.normal));
    }

    static PortalPose of(PortalPair.End end, double tick, PortalFrame frame) {
        var local = of(end.opening(), end.motion().at(tick));
        return frame == null ? local : new PortalPose(local, frame);
    }

    static PortalPose of(PortalPair.Opening opening, PortalPlacement placement) {
        var origin = opening.origin();
        boolean alongX = opening.facing().getStepZ() != 0;
        double halfWidth = opening.width() * 0.5;
        double halfHeight = opening.height() * 0.5;
        var center = new Vector3d(origin.getX() + (alongX ? halfWidth : 0.5), origin.getY() + halfHeight,
            origin.getZ() + (alongX ? 0.5 : halfWidth));
        var tangent = alongX ? new Vector3d(1, 0, 0) : new Vector3d(0, 0, 1);
        var normal = new Vector3d(opening.facing().getStepX(), 0, opening.facing().getStepZ());
        return new PortalPose(center, tangent, normal, halfWidth, halfHeight, placement);
    }

    /** Roll about the facing, then pitch about the horizontal edge, then yaw about world up. */
    static Matrix3d rotation(Vector3d anchorNormal, PortalPlacement placement) {
        var matrix = new Matrix3d();
        if (placement.yaw() == 0 && placement.pitch() == 0 && placement.roll() == 0) return matrix;
        var pitchAxis = new Vector3d(UP).cross(anchorNormal).normalize();
        return matrix.rotation(Math.toRadians(-placement.yaw()), UP)
            .rotate(Math.toRadians(placement.pitch()), pitchAxis)
            .rotate(Math.toRadians(-placement.roll()), anchorNormal);
    }

    /** Maps the unplaced opening's space onto this pose. */
    Matrix4x3d place() {
        return new Matrix4x3d().translation(center).mul(new Matrix4x3d().set(rotation))
            .translate(-anchorCenter.x, -anchorCenter.y, -anchorCenter.z);
    }

    /** Maps world points into the unplaced opening's space, where the Optics definition applies. */
    Matrix4x3d unplace() {
        return place().invert();
    }

    /** Signed distance from the plane; positive on the side the endpoint faces. */
    double side(double x, double y, double z) {
        return (x - center.x) * normal.x + (y - center.y) * normal.y + (z - center.z) * normal.z;
    }

    /**
     * The world transform for a view through {@code source}, seen from its front or back, to {@code target}.
     * For a mirror, pass the same endpoint twice.
     */
    static Link link(PortalPair.End source, PortalPose sourcePose, PortalPair.End target, PortalPose targetPose,
                     boolean front) {
        boolean mirror = source.id().equals(target.id());
        var from = source.opening().definition(source.id(), mirror ? null : target.id());
        var to = mirror ? from : target.opening().definition(target.id(), source.id());
        var toward = from.toward(to, front);
        var transform = targetPose.place().mul(affine(toward)).mul(sourcePose.unplace());
        double scale = toward.scale();
        var rotation = new Matrix3d(transform.m00(), transform.m01(), transform.m02(), transform.m10(), transform.m11(),
            transform.m12(), transform.m20(), transform.m21(), transform.m22()).scale(1.0 / scale);
        var clip = new Vector3d(targetPose.normal).mul(front != mirror ? 1 : -1);
        return new Link(transform, rotation, scale, new Vector3d(targetPose.center), clip, mirror);
    }

    private static Matrix4x3d affine(Similarity similarity) {
        var origin = similarity.point(Vec3d.ZERO);
        var x = similarity.point(Vec3d.UNIT_X).subtract(origin);
        var y = similarity.point(Vec3d.UNIT_Y).subtract(origin);
        var z = similarity.point(Vec3d.UNIT_Z).subtract(origin);
        return new Matrix4x3d(x.x(), x.y(), x.z(), y.x(), y.y(), y.z(), z.x(), z.y(), z.z(),
            origin.x(), origin.y(), origin.z());
    }

    /**
     * A view or travel transform. {@code rotation} has no scale and its determinant is negative for a mirror.
     * {@code clipNormal} points from the exit plane toward the virtual eye; geometry on that side is hidden.
     */
    record Link(Matrix4x3d transform, Matrix3d rotation, double scale, Vector3d exit, Vector3d clipNormal,
                boolean mirror) {
        Vector3d point(double x, double y, double z) {
            return transform.transformPosition(new Vector3d(x, y, z));
        }

        Vector3d vector(double x, double y, double z) {
            return transform.transformDirection(new Vector3d(x, y, z));
        }

        Vec3 velocity(Vec3 position, Vec3 incoming, PortalFrame entry, PortalFrame destination) {
            var relative = entry == null ? incoming : incoming.subtract(entry.velocityAt(position));
            var mapped = vector(relative.x, relative.y, relative.z);
            var result = new Vec3(mapped.x, mapped.y, mapped.z);
            if (destination == null) return result;
            var at = point(position.x, position.y, position.z);
            return result.add(destination.velocityAt(new Vec3(at.x, at.y, at.z)));
        }

        Vector3d direction(double x, double y, double z) {
            return rotation.transform(new Vector3d(x, y, z)).normalize();
        }
    }
}
