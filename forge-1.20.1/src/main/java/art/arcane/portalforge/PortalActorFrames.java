package art.arcane.portalforge;

import com.mojang.datafixers.util.Pair;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.fml.event.lifecycle.InterModProcessEvent;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

final class PortalActorFrames {
    private static Function<ResourceKey<Level>, List<Pair<AABB, Matrix4dc>>> layouts = dimension -> List.of();

    private PortalActorFrames() {
    }

    @SuppressWarnings("unchecked")
    static void connect(InterModProcessEvent event) {
        event.getIMCStream("cubism_portal_storage_frames_v1"::equals)
            .filter(message -> message.senderModId().equals("cubism"))
            .forEach(message -> layouts =
                (Function<ResourceKey<Level>, List<Pair<AABB, Matrix4dc>>>) message.messageSupplier().get());
    }

    static List<Pair<AABB, Matrix4dc>> in(ResourceLocation dimension) {
        return layouts.apply(ResourceKey.create(Registries.DIMENSION, dimension));
    }

    static Matrix4dc at(List<Pair<AABB, Matrix4dc>> frames, double x, double z) {
        for (var frame : frames) {
            var bounds = frame.getFirst();
            if (x >= bounds.minX && x < bounds.maxX && z >= bounds.minZ && z < bounds.maxZ) {
                return frame.getSecond();
            }
        }
        return null;
    }

    static List<AABB> queryRegions(ResourceLocation dimension, List<AABB> regions) {
        var frames = in(dimension);
        if (frames.isEmpty()) return regions;
        var result = new ArrayList<AABB>();
        for (var region : regions) {
            var center = region.getCenter();
            var source = at(frames, center.x, center.z);
            if (source == null) {
                result.add(region);
                continue;
            }
            for (var frame : frames) {
                var target = frame.getSecond();
                AABB projected = region;
                if (source != target) {
                    var transform = new Matrix4d(target).invert().mul(source);
                    var min = new Vector3d();
                    var max = new Vector3d();
                    transform.transformAab(region.minX, region.minY, region.minZ, region.maxX, region.maxY, region.maxZ, min, max);
                    projected = new AABB(min.x, min.y, min.z, max.x, max.y, max.z);
                }
                var bounds = frame.getFirst();
                if (bounds.intersects(projected)) result.add(bounds.intersect(projected));
            }
        }
        return result;
    }

    static PortalContraptions.Pose project(PortalContraptions.Pose pose, List<Pair<AABB, Matrix4dc>> frames,
                                         Matrix4dc destination, Matrix4dc inverseDestination) {
        var origin = pose.origin();
        var source = at(frames, origin.x, origin.z);
        if (source == null || source == destination) return pose;
        var transform = new Matrix4d(inverseDestination).mul(source);
        var position = transform.transformPosition(new Vector3d(origin.x, origin.y, origin.z));
        var rotation = new Quaternionf(transform.getNormalizedRotation(new Quaterniond())).mul(pose.rotation());
        return new PortalContraptions.Pose(pose.entity(), pose.dimension(), pose.revision(),
            new Vec3(position.x, position.y, position.z), rotation, pose.light(), pose.wheelAngle());
    }
}
