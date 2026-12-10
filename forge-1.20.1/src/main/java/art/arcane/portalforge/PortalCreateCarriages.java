package art.arcane.portalforge;

import com.mojang.logging.LogUtils;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Optional boundary to Voxy's server-thread Create carriage snapshots. */
final class PortalCreateCarriages {
    private static final String VOXY = "me.cortex.voxy.commonImpl.compat.create.";
    private static final int CACHE_SIZE = 256;
    private final Map<UUID, ShapeRevision> shapes = new LinkedHashMap<>(16, 0.75F, true);
    private Api api;
    private boolean unavailable;
    private long revision;

    List<Actor> sample(ServerLevel world, List<AABB> regions, int limit, boolean bogeys, boolean animation) {
        if (limit <= 0 || unavailable) return List.of();
        try {
            if (api == null) api = new Api();
            var dimension = world.dimension().location();
            var result = new ArrayList<Actor>();
            for (Object sample : (List<?>) api.sample.invoke(api.source, world, regions, limit)) {
                var id = (UUID) api.actor.invoke(sample);
                var live = (UUID) api.liveActor.invoke(sample);
                var geometry = api.geometry.invoke(sample);
                var shape = body(id, geometry);
                var origin = (Vec3) api.origin.invoke(sample);
                var rotation = (Quaternionf) api.rotation.invoke(sample);
                int light = (int) api.light.invoke(sample);
                result.add(new Actor(shape, new PortalContraptions.Pose(id, dimension, shape.revision(),
                    origin, rotation, light), live));
                if (bogeys && result.size() < limit) {
                    addBogeys(result, dimension, id, sample, light, limit, animation);
                }
                if (result.size() == limit) break;
            }
            return result;
        } catch (ClassNotFoundException olderVoxy) {
            unavailable = true;
        } catch (ReflectiveOperationException | LinkageError failure) {
            unavailable = true;
            LogUtils.getLogger().error("Could not read Voxy's Create carriage snapshots for Optics", failure);
        }
        return List.of();
    }

    private PortalContraptions.Shape body(UUID id, Object geometry) throws ReflectiveOperationException {
        var cached = shapes.get(id);
        long sourceRevision = (long) api.shapeRevision.invoke(geometry);
        if (cached != null && cached.sourceRevision() == sourceRevision) return cached.shape();
        var parts = new ArrayList<PortalContraptions.Part>();
        for (Object entry : (List<?>) api.blocks.invoke(geometry)) {
            var block = (StructureBlockInfo) entry;
            parts.add(new PortalContraptions.Part(block.pos(), Block.getId(block.state())));
        }
        var shape = new PortalContraptions.Shape(id, ++revision, List.copyOf(parts));
        remember(id, new ShapeRevision(sourceRevision, shape));
        return shape;
    }

    private void addBogeys(List<Actor> result, ResourceLocation dimension, UUID carriage, Object sample, int light,
                           int limit, boolean animation) throws ReflectiveOperationException {
        var styles = (List<?>) api.bogeys.invoke(sample);
        var poses = (List<?>) api.bogeyPoses.invoke(sample);
        for (int i = 0; i < Math.min(styles.size(), poses.size()) && result.size() < limit; i++) {
            var id = UUID.nameUUIDFromBytes((carriage + ":bogey:" + i).getBytes(StandardCharsets.UTF_8));
            var given = styles.get(i);
            var style = new PortalContraptions.BogeyStyle((ResourceLocation) api.styleId.invoke(given),
                (ResourceLocation) api.sizeId.invoke(given), (CompoundTag) api.styleData.invoke(given));
            var cached = shapes.get(id);
            PortalContraptions.Shape shape;
            if (cached != null && style.equals(cached.shape().bogey())) {
                shape = cached.shape();
            } else {
                shape = new PortalContraptions.Shape(id, ++revision, List.of(), style);
                remember(id, new ShapeRevision(0, shape));
            }
            var pose = poses.get(i);
            var origin = (Vec3) api.bogeyOrigin.invoke(pose);
            var rotation = (Quaternionf) api.bogeyRotation.invoke(pose);
            double angle = animation && api.bogeyWheelAngle != null ? (double) api.bogeyWheelAngle.invoke(pose) : 0;
            result.add(new Actor(shape, new PortalContraptions.Pose(id, dimension, shape.revision(),
                origin, rotation, light, angle), null));
        }
    }

    private void remember(UUID id, ShapeRevision entry) {
        shapes.put(id, entry);
        if (shapes.size() > CACHE_SIZE) shapes.remove(shapes.keySet().iterator().next());
    }

    void clear() {
        api = null;
        shapes.clear();
        unavailable = false;
    }

    record Actor(PortalContraptions.Shape shape, PortalContraptions.Pose pose, UUID liveActor) {}
    private record ShapeRevision(long sourceRevision, PortalContraptions.Shape shape) {}

    private static final class Api {
        final Object source;
        final Method sample, actor, liveActor, geometry, origin, rotation, light, shapeRevision, blocks;
        final Method bogeys, bogeyPoses, styleId, sizeId, styleData, bogeyOrigin, bogeyRotation, bogeyWheelAngle;

        Api() throws ReflectiveOperationException {
            var provider = Class.forName(VOXY + "CreatePortalCarriages");
            var view = Class.forName(VOXY + "CreatePortalCarriages$Sample");
            var body = Class.forName(VOXY + "CreatePortalCarriages$Geometry");
            var info = Class.forName(VOXY + "CreateCarriageData$BogeyInfo");
            var pose = Class.forName(VOXY + "CreateCarriageData$BogeyPose");
            source = provider.getConstructor().newInstance();
            sample = provider.getMethod("sample", ServerLevel.class, List.class, int.class);
            actor = view.getMethod("actor");
            liveActor = view.getMethod("liveActor");
            geometry = view.getMethod("geometry");
            origin = view.getMethod("origin");
            rotation = view.getMethod("rotation");
            light = view.getMethod("light");
            shapeRevision = body.getMethod("revision");
            blocks = body.getMethod("blocks");
            bogeys = view.getMethod("bogeys");
            bogeyPoses = view.getMethod("bogeyPoses");
            styleId = info.getMethod("styleId");
            sizeId = info.getMethod("sizeId");
            styleData = info.getMethod("data");
            bogeyOrigin = pose.getMethod("origin");
            bogeyRotation = pose.getMethod("rotation");
            bogeyWheelAngle = wheelAngle(pose);
        }

        private static Method wheelAngle(Class<?> pose) {
            try {
                return pose.getMethod("wheelAngle");
            } catch (NoSuchMethodException olderVoxy) {
                return null;
            }
        }
    }
}
