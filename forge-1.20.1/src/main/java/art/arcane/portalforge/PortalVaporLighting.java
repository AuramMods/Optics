package art.arcane.portalforge;

import art.arcane.optics.stream.EnvironmentState;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.BlockGetter;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/** Bridges the streamed terrain to AuramCore's GPU Vapor solver. */
final class PortalVaporLighting implements AutoCloseable {
    private static final int IDLE_FRAMES = 120;
    private final Map<PortalSection.Key, Region> regions = new HashMap<>();
    private final Map<PortalSection.Key, SectionMask> masks = new HashMap<>();
    private AutoCloseable volumes;
    private Method needsTerrain;
    private Method packSection;
    private Method visible;
    private Method texture;
    private Method retire;
    private boolean unavailable;

    Sample sample(BlissPortalMask.View view, BlissPortalTerrain.Destination path, PortalTerrainCache cache, int frame,
                  EnvironmentState environment) {
        if (unavailable) return null;
        if (volumes == null) {
            PortalFrameBudget.FRAME.run(PortalFrameBudget.Work.FIELDS, this::open);
            return null;
        }
        var opening = view.root().target().opening();
        try {
            var dimension = opening.dimension();
            var exit = view.root().destinationBlock(ClientPortalViews.animationTime());
            if (!(boolean) needsTerrain.invoke(volumes, dimension, exit)) return null;
            var key = new PortalSection.Key(dimension, SectionPos.asLong(exit));
            var region = regions.computeIfAbsent(key, Region::new);
            region.frame = frame;
            var snapshot = region.update(cache);
            if (snapshot == null) return null;
            var descriptor = (float[]) visible.invoke(volumes, dimension, exit, frame, snapshot,
                environment.world().clockTime(), environment.sky().rain());
            if (descriptor == null) return null;
            var eye = path.eye();
            var origin = new Vector4f((float) (eye.x() - descriptor[0]), (float) (eye.y() - descriptor[1]),
                (float) (eye.z() - descriptor[2]), descriptor[3] + 1);
            var minimum = new Vector3f(descriptor[4], descriptor[5], descriptor[6]);
            var maximum = new Vector3f(descriptor[7], descriptor[8], descriptor[9]);
            var phase = new Vector4f((int) descriptor[0] & 511, (int) descriptor[1] & 511,
                (int) descriptor[2] & 511, descriptor[10]);
            return new Sample(origin, minimum, maximum, phase);
        } catch (ReflectiveOperationException failure) {
            failed(failure);
            return null;
        }
    }

    int texture() {
        if (volumes == null) return 0;
        try {
            return (int) texture.invoke(volumes);
        } catch (ReflectiveOperationException failure) {
            failed(failure);
            return 0;
        }
    }

    void finish(PortalTerrainCache cache, int frame) {
        if (volumes == null) return;
        regions.values().removeIf(region -> frame - region.frame > IDLE_FRAMES);
        masks.entrySet().removeIf(entry -> cache.sections().get(entry.getKey()) != entry.getValue().terrain());
        try {
            retire.invoke(volumes, frame);
        } catch (ReflectiveOperationException failure) {
            failed(failure);
        }
    }

    private boolean open() {
        if (unavailable) return false;
        if (volumes != null) return true;
        try {
            var type = Class.forName("art.arcane.auram.vapor.client.PortalVaporVolumes");
            needsTerrain = type.getMethod("needsTerrain", ResourceLocation.class, BlockPos.class);
            packSection = type.getMethod("packSection", BlockGetter.class, long.class);
            visible = type.getMethod("visible", ResourceLocation.class, BlockPos.class, int.class, Map.class,
                long.class, float.class);
            texture = type.getMethod("texture");
            retire = type.getMethod("retire", int.class);
            volumes = (AutoCloseable) type.getConstructor().newInstance();
            return true;
        } catch (ClassNotFoundException oldCore) {
            unavailable = true;
            return false;
        } catch (ReflectiveOperationException failure) {
            failed(failure);
            return false;
        }
    }

    private void failed(ReflectiveOperationException failure) {
        unavailable = true;
        LogUtils.getLogger().error("Could not bind AuramCore's destination Vapor field", failure);
        close();
    }

    @Override
    public void close() {
        regions.clear();
        masks.clear();
        if (volumes == null) return;
        try {
            volumes.close();
        } catch (Exception failure) {
            LogUtils.getLogger().error("Could not release AuramCore's destination Vapor field", failure);
        } finally {
            volumes = null;
        }
    }

    record Sample(Vector4f origin, Vector3f minimum, Vector3f maximum, Vector4f phase) {}

    private record SectionMask(PortalTerrainCache.Resident terrain, long[] occupied) {}

    private final class Region {
        private final PortalSection.Key[] keys = new PortalSection.Key[27];
        private final PortalTerrainCache.Resident[] resident = new PortalTerrainCache.Resident[keys.length];
        private Map<Long, long[]> snapshot = Map.of();
        private int frame;

        private Region(PortalSection.Key region) {
            var section = SectionPos.of(region.section());
            int i = 0;
            for (int y = -1; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    for (int x = -1; x <= 1; x++) {
                        long position = SectionPos.asLong(section.x() + x, section.y() + y, section.z() + z);
                        keys[i++] = new PortalSection.Key(region.dimension(), position);
                    }
                }
            }
        }

        private Map<Long, long[]> update(PortalTerrainCache cache) throws ReflectiveOperationException {
            boolean changed = false;
            for (int index = 0; index < keys.length; index++) {
                var key = keys[index];
                var section = cache.sections().get(key);
                if (resident[index] == section) continue;
                changed = true;
                if (section == null) continue;
                var mask = masks.get(key);
                if (mask != null && mask.terrain() == section) continue;
                long[] blocked;
                if (section.inputs().empty()) blocked = new long[0];
                else {
                    if (!PortalFrameBudget.FRAME.take(PortalFrameBudget.Work.FIELDS, 0)) return null;
                    try {
                        blocked = (long[]) packSection.invoke(null, section.inputs(), key.section());
                    } finally {
                        PortalFrameBudget.FRAME.finish();
                    }
                }
                masks.put(key, new SectionMask(section, blocked));
            }
            if (!changed) return snapshot;
            var updated = new HashMap<Long, long[]>();
            for (int index = 0; index < keys.length; index++) {
                var key = keys[index];
                resident[index] = cache.sections().get(key);
                if (resident[index] != null) updated.put(key.section(), masks.get(key).occupied());
            }
            snapshot = Map.copyOf(updated);
            return snapshot;
        }
    }
}
