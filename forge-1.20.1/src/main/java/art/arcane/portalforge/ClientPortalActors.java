package art.arcane.portalforge;

import net.minecraft.resources.ResourceLocation;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;

/** Client-side Create snapshots. Several views can draw the same actor without simulating it again. */
final class ClientPortalActors {
    private static final Map<UUID, PortalContraptions.Shape> SHAPES = new HashMap<>();
    private static Map<UUID, Track> tracks = Map.of();
    private static Map<ResourceLocation, List<Track>> worlds = Map.of();
    private static int tick;
    private static long generation;

    private ClientPortalActors() {
    }

    static void shape(PortalContraptions.Shape shape) {
        var previous = SHAPES.get(shape.entity());
        if (previous == null || previous.revision() < shape.revision()) {
            SHAPES.put(shape.entity(), shape);
            generation++;
        }
    }

    static void frame(PortalContraptions.Frame frame) {
        if (frame.tick() < tick) return;
        var next = new HashMap<UUID, Track>();
        var byDimension = new HashMap<ResourceLocation, List<Track>>();
        long received = System.nanoTime();
        long interval = Math.clamp(frame.tick() - tick, 1, 8) * 50_000_000L;
        for (var pose : frame.poses()) {
            var shape = SHAPES.get(pose.entity());
            if (shape == null || shape.revision() != pose.revision()) continue;
            var previous = tracks.get(pose.entity());
            var before = previous != null && previous.current().dimension().equals(pose.dimension())
                && previous.current().revision() == pose.revision() ? previous.current() : pose;
            var track = new Track(shape, before, pose, received, interval);
            next.put(pose.entity(), track);
            byDimension.computeIfAbsent(pose.dimension(), ignored -> new ArrayList<>()).add(track);
        }
        if (SHAPES.keySet().retainAll(next.keySet())) generation++;
        tick = frame.tick();
        tracks = next;
        worlds = byDimension;
    }

    static List<Track> in(ResourceLocation dimension) {
        return worlds.getOrDefault(dimension, List.of());
    }

    static PortalContraptions.Shape shape(UUID id) {
        return SHAPES.get(id);
    }

    static boolean usesBogey(PortalContraptions.BogeyStyle style) {
        return SHAPES.values().stream().anyMatch(shape -> style.equals(shape.bogey()));
    }

    static long generation() {
        return generation;
    }

    static void reset() {
        SHAPES.clear();
        tracks = Map.of();
        worlds = Map.of();
        tick = 0;
        generation++;
    }

    record Track(PortalContraptions.Shape shape, PortalContraptions.Pose previous, PortalContraptions.Pose current,
                 long received, long interval) {
        PortalContraptions.Pose interpolate(long now, UnaryOperator<PortalContraptions.Pose> inDestination) {
            var previous = inDestination.apply(this.previous);
            var current = inDestination.apply(this.current);
            float fraction = Math.clamp((now - received) / (float) interval, 0.0F, 1.0F);
            var origin = previous.origin().lerp(current.origin(), fraction);
            var rotation = new Quaternionf(previous.rotation()).slerp(current.rotation(), fraction);
            double wheelAngle = previous.wheelAngle() + fraction * (current.wheelAngle() - previous.wheelAngle());
            return new PortalContraptions.Pose(current.entity(), current.dimension(), current.revision(),
                origin, rotation, current.light(), wheelAngle);
        }
    }
}
