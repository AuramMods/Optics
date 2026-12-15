package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalFrame;
import art.arcane.portalforge.api.PortalShips;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class ClientShips {
    private static final Timeline timeline = new Timeline();
    private static final Map<ResourceLocation, Hull> hulls = new HashMap<>();
    private static final Set<UUID> acknowledged = new HashSet<>();
    private static double clock;
    static long sampleTime;

    record Cut(Vec3 point, Vec3 normal) {
        double distance(Vec3 position) { return normal.dot(position.subtract(point)); }

        static void apply(int uniform, Cut cut, double posX, double posY, double posZ) {
            if (cut == null) org.lwjgl.opengl.GL33C.glUniform4f(uniform, 0, 0, 0, 1);
            else org.lwjgl.opengl.GL33C.glUniform4f(uniform, (float) cut.normal.x, (float) cut.normal.y, (float) cut.normal.z,
                (float) cut.distance(new Vec3(posX, posY, posZ)));
        }
    }

    record Hull(UUID id, ResourceLocation world, Vec3 origin, PortalFrame frame, Cut cut) {
        Hull(UUID id, ResourceLocation world, Vec3 origin, PortalFrame frame) { this(id, world, origin, frame, null); }

        List<Hull> split(VesselSync.Slice slice) {
            if (slice == null) return List.of(this);
            var mapping = slice.mapping();
            return List.of(new Hull(id, world, origin, frame, new Cut(mapping.pivot(), slice.normal())),
                new Hull(id, world, origin, VesselGate.map(mapping, frame), new Cut(mapping.center(), slice.exitNormal())));
        }
        Vec3 point(Vec3 storage) { return frame.world(storage.subtract(origin)); }
        org.joml.Quaterniond relativeTo(Hull source) {
            return frame.rotation().mul(source.frame.rotation().conjugate());
        }
        art.arcane.optics.math.Vec3d point(art.arcane.optics.math.Vec3d storage) {
            var result = point(new Vec3(storage.x(), storage.y(), storage.z()));
            return new art.arcane.optics.math.Vec3d(result.x, result.y, result.z);
        }
        org.joml.AxisAngle4f rotation() { return axis(frame.rotation()); }
    }

    private static final Map<UUID, List<Hull>> pieces = new HashMap<>();
    private static final List<Hull> TERRAIN = java.util.Collections.singletonList(null);

    static List<Hull> pieces(Hull hull) {
        return hull == null ? TERRAIN : pieces.computeIfAbsent(hull.id(), ignored -> hull.split(ClientTransit.slice(hull.id())));
    }

    static org.joml.AxisAngle4f axis(org.joml.Quaterniond rotation) {
        double length = Math.sqrt(rotation.x * rotation.x + rotation.y * rotation.y + rotation.z * rotation.z);
        if (length < 1e-14) return new org.joml.AxisAngle4f();
        return new org.joml.AxisAngle4f((float) (2 * Math.atan2(length, rotation.w)), (float) (rotation.x / length),
            (float) (rotation.y / length), (float) (rotation.z / length));
    }

    static final class Timeline {
        private final Map<UUID, ShipTracking.Sample> samples = new HashMap<>();
        private final Map<UUID, PortalFrame> before = new HashMap<>();
        private long sequence = -1;
        private long tick;
        private double start;
        private double duration;

        boolean receive(ShipTracking.Batch batch, double now) {
            if (batch.sequence() <= sequence || batch.tick() < tick) return false;
            var next = new HashMap<UUID, PortalFrame>();
            for (var sample : batch.samples()) {
                var old = samples.get(sample.id());
                if (sample.remote() == null || old == null || old.remote() == null || !old.world().equals(sample.world())
                    || !old.origin().equals(sample.origin()) || old.remote().center().distanceToSqr(sample.remote().center()) > 1024) continue;
                next.put(sample.id(), at(old, now));
            }
            duration = Math.clamp(batch.tick() - tick, 1, 4);
            start = now;
            tick = batch.tick();
            sequence = batch.sequence();
            before.clear();
            before.putAll(next);
            samples.clear();
            for (var sample : batch.samples()) samples.put(sample.id(), sample);
            return true;
        }

        PortalFrame at(ShipTracking.Sample sample, double now) {
            var previous = before.get(sample.id());
            return previous == null ? sample.remote() : previous.interpolate(sample.remote(), (now - start) / duration);
        }

        void clear() {
            samples.clear();
            before.clear();
            sequence = -1;
            tick = 0;
        }
    }

    static void update(ShipTracking.Batch batch) {
        if (timeline.receive(batch, ClientPortalViews.animationTime())) {
            acknowledged.retainAll(timeline.samples.keySet());
            if (batch.samples().isEmpty()) hulls.clear();
        }
    }

    static void jump(UUID id, PortalFrame frame) {
        timeline.before.remove(id);
        timeline.samples.computeIfPresent(id, (key, sample) -> sample.remote() == null ? sample
            : new ShipTracking.Sample(id, sample.world(), sample.origin(), frame));
        hulls.remove(ShipTracking.mesh(id));
        pieces.remove(id);
    }

    static void arrival(ShipTracking.Arrival arrival) {
        PortalBoarding.received(Minecraft.getInstance().player, arrival.id(), arrival.inherited(), arrival.anchor());
    }

    static void untrack(UUID id) {
        acknowledged.remove(id);
        hulls.remove(ShipTracking.mesh(id));
        pieces.remove(id);
        PortalShips.beginRenderFrame();
    }

    static void begin() {
        sampleTime = System.nanoTime();
        hulls.clear();
        pieces.clear();
        var game = Minecraft.getInstance();
        if (game.level == null || timeline.samples.isEmpty()) return;
        clock = ClientPortalViews.animationTime();
        for (var sample : timeline.samples.values()) {
            var frame = sample.remote() == null ? PortalShips.render(game.level, sample.id(), game.getFrameTime()) : timeline.at(sample, clock);
            if (frame == null) {
                acknowledged.remove(sample.id());
                continue;
            }
            hulls.put(ShipTracking.mesh(sample.id()), new Hull(sample.id(), sample.world(), Vec3.atLowerCornerOf(sample.origin()), frame));
            if (sample.remote() == null && !acknowledged.contains(sample.id()) && PortalShips.finalized(game.level, sample.id())) {
                acknowledged.add(sample.id());
                PortalViews.SHIP_VIEWS.sendToServer(new ShipTracking.Ready(sample.id()));
            }
        }
    }

    static Hull hull(ResourceLocation mesh, ResourceLocation world) {
        var hull = hulls.get(mesh);
        return hull != null && hull.world().equals(world) ? hull : null;
    }

    static Map<ResourceLocation, Hull> ships() { return hulls; }

    static boolean dynamic(PortalViews.Root root) {
        if (root.mounted()) return true;
        if (hulls.isEmpty()) return false;
        var world = root.target().opening().dimension();
        var exit = Vec3.atCenterOf(root.destinationBlock(clock));
        for (var hull : hulls.values()) {
            var slice = ClientTransit.slice(hull.id());
            if (hull.world().equals(world) && (hull.frame().center().distanceToSqr(exit) < 16384 || slice != null && slice.near(exit))) return true;
        }
        return false;
    }

    static void clear() {
        ClientTransit.clear();
        pieces.clear();
        timeline.clear();
        acknowledged.clear();
        hulls.clear();
    }
}
