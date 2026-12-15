package art.arcane.portalforge;

import art.arcane.optics.math.Vec3d;
import com.mojang.datafixers.util.Pair;
import com.mojang.logging.LogUtils;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import org.joml.AxisAngle4f;
import org.joml.FrustumIntersection;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;

import static org.lwjgl.opengl.GL33C.*;

/** Poses the resident Create meshes once for the color and light-space views. */
final class PortalCreateGeometry {
    private static final boolean PROBE = Boolean.getBoolean("optics.portal.createProbe");
    // Bounds the built-in shaft and cog partials about their block center.
    private static final float ROTOR_RADIUS = 2.0F;
    private final PortalTerrainCache cache;
    private final Map<View, List<Instance>> views = new HashMap<>();
    private final Map<ResourceLocation, List<Pair<AABB, Matrix4dc>>> frames = new HashMap<>();
    private long tick;
    private float partial;
    private long sampleTime;
    private int actorProbeDraws;
    private int rotorProbeDraws;

    PortalCreateGeometry(PortalTerrainCache cache) {
        this.cache = cache;
    }

    void beginFrame(long tick, float partial, long sampleTime) {
        views.clear();
        frames.clear();
        this.tick = tick;
        this.partial = partial;
        this.sampleTime = sampleTime;
    }

    List<Instance> in(ResourceLocation world, Vec3d reference) {
        var storageFrames = frames.computeIfAbsent(world, PortalActorFrames::in);
        var destination = PortalActorFrames.at(storageFrames, reference.x(), reference.z());
        return views.computeIfAbsent(new View(world, destination), view -> pose(world, storageFrames, destination));
    }

    private List<Instance> pose(ResourceLocation world, List<Pair<AABB, Matrix4dc>> storageFrames,
                                Matrix4dc destination) {
        List<Instance> instances = new ArrayList<>();
        for (var entry : cache.sections().entrySet()) {
            var rotors = entry.getValue().rotors();
            var carrier = ClientShips.hull(entry.getKey().dimension(), world);
            if (carrier == null && (rotors.isEmpty() || !world.equals(entry.getKey().dimension()))) continue;
            var section = SectionPos.of(entry.getKey().section());
            if (carrier != null && entry.getValue().mesh() != null) for (var hull : ClientShips.pieces(carrier)) {
                var corner = hull.point(new Vec3d(section.minBlockX(), section.minBlockY(), section.minBlockZ()));
                instances.add(new Instance(entry.getValue().mesh(), corner, 29, hull.rotation(), -1, hull.id(), null, 0, false, 0, hull.cut()));
            }
            var samples = ClientPortalViews.kinetics(entry.getKey());
            for (var rotor : rotors) {
                var mesh = cache.rotor(rotor.state());
                if (mesh == null) continue;
                var pos = rotor.position();
                var origin = new Vec3d(section.minBlockX() + pos.getX() + 0.5,
                    section.minBlockY() + pos.getY() + 0.5, section.minBlockZ() + pos.getZ() + 0.5);
                var motion = samples.get(PortalKinetics.cell(pos));
                boolean sampled = motion != null && motion.state() == Block.getId(rotor.state());
                var axis = rotor.state().getValue(BlockStateProperties.AXIS);
                var rotation = new AxisAngle4f(sampled ? motion.angle(tick, partial) : 0,
                    axis.choose(1, 0, 0), axis.choose(0, 1, 0), axis.choose(0, 0, 1));
                for (var hull : ClientShips.pieces(carrier)) {
                    var spin = hull == null ? rotation : ClientShips.axis(hull.frame().rotation().mul(new org.joml.Quaterniond().set(rotation)));
                    instances.add(new Instance(mesh, hull == null ? origin : hull.point(origin), ROTOR_RADIUS, spin, rotor.light(), null,
                        rotor.state(), sampled ? motion.speed() : 0.0F, false, 0, hull == null ? null : hull.cut()));
                }
            }
        }
        UnaryOperator<PortalContraptions.Pose> inDestination = UnaryOperator.identity();
        if (destination != null) {
            var inverse = new Matrix4d(destination).invert();
            // Interpolation over storage positions can put a moving train between the strips.
            inDestination = pose -> PortalActorFrames.project(pose, storageFrames, destination, inverse);
        }
        for (var track : ClientPortalActors.in(world)) {
            var actor = cache.actor(track.shape());
            if (actor == null || actor.mesh == null) continue;
            var pose = track.interpolate(sampleTime, inDestination);
            var origin = pose.origin();
            instances.add(new Instance(actor.mesh, new Vec3d(origin.x, origin.y, origin.z), actor.radius,
                new AxisAngle4f(pose.rotation()).normalize(), pose.light(), pose.entity(), null, 0,
                actor.animated, pose.wheelAngle(), null));
        }
        for (var entry : ClientShips.ships().entrySet()) {
            if (!world.equals(entry.getValue().world())) continue;
            for (var track : ClientPortalActors.in(entry.getKey())) {
                var actor = cache.actor(track.shape());
                if (actor == null || actor.mesh == null) continue;
                var pose = track.interpolate(sampleTime, UnaryOperator.identity());
                for (var hull : ClientShips.pieces(entry.getValue())) {
                    var origin = hull.point(pose.origin());
                    var rotation = hull.frame().rotation().mul(new org.joml.Quaterniond(pose.rotation()));
                    instances.add(new Instance(actor.mesh, new Vec3d(origin.x, origin.y, origin.z), actor.radius,
                        ClientShips.axis(rotation), pose.light(), pose.entity(), null, 0, actor.animated, pose.wheelAngle(), hull.cut()));
                }
            }
        }
        return instances;
    }

    int drawView(List<Instance> instances, Program program, BlissPortalTerrain.Destination path, FrustumIntersection frustum,
                 ResourceLocation world) {
        int draws = 0;
        var plane = path.clipNormal();
        for (var instance : instances) {
            var offset = instance.origin().subtract(path.eye());
            float distance = (float) instance.origin().subtract(path.exit()).dot(plane);
            if (distance > instance.radius() || !instance.intersects(frustum, offset)) continue;
            glUniform4f(program.exitPlane(), (float) plane.x(), (float) plane.y(), (float) plane.z(), distance);
            program.draw(instance, offset);
            draws++;
            if (PROBE) probe(instance, world);
        }
        return draws;
    }

    private void probe(Instance instance, ResourceLocation world) {
        var rotation = instance.rotation();
        if (instance.entity() == null) {
            if (rotorProbeDraws++ % 60 == 0) {
                LogUtils.getLogger().info("Optics Create probe block={} speed={} angle={} uploads={}",
                    instance.rotor().getBlock(), instance.speed(), rotation.angle, cache.uploads());
            }
        } else if (actorProbeDraws++ % 59 == 0) {
            var origin = instance.origin();
            var position = new net.minecraft.world.phys.Vec3(origin.x(), origin.y(), origin.z());
            LogUtils.getLogger().info("Optics Create contraption probe entity={} dimension={} origin={} rotation={} animated={} wheel={} uploads={}",
                instance.entity(), world, position, rotation, instance.animated(), instance.wheelAngle(), cache.uploads());
        }
    }

    private record View(ResourceLocation world, Matrix4dc frame) {}

    record Instance(PortalTerrainCache.GpuMesh mesh, Vec3d origin, float radius, AxisAngle4f rotation, int light,
                    UUID entity, BlockState rotor, float speed, boolean animated, double wheelAngle, ClientShips.Cut cut) {
        boolean intersects(FrustumIntersection frustum, Vec3d offset) {
            return frustum.testSphere((float) offset.x(), (float) offset.y(), (float) offset.z(), radius);
        }
    }

    record Program(int sectionOffset, int exitPlane, int rotating, int rotor, int light, int wheel, int cut) {
        static Program of(int id) {
            return new Program(glGetUniformLocation(id, "sectionOffset"), glGetUniformLocation(id, "exitPlane"),
                glGetUniformLocation(id, "rotating"), glGetUniformLocation(id, "rotor"),
                glGetUniformLocation(id, "rotorLight"), glGetUniformLocation(id, "wheel"), glGetUniformLocation(id, "vesselCut"));
        }

        void draw(Instance instance, Vec3d offset) {
            ClientShips.Cut.apply(cut, instance.cut(), instance.origin().x(), instance.origin().y(), instance.origin().z());
            var rotation = instance.rotation();
            glUniform1i(rotating, instance.light() == -1 ? 3 : instance.animated() ? 2 : 1);
            if (instance.animated()) {
                double radians = Math.toRadians(instance.wheelAngle() % 360.0);
                glUniform3f(wheel, (float) Math.sin(radians), (float) Math.cos(radians) - 1,
                    PortalBogeyMotion.beltPhase(instance.wheelAngle()));
            }
            glUniform4f(rotor, rotation.x, rotation.y, rotation.z, rotation.angle);
            glUniform2f(light, (instance.light() & 15) * 16, (instance.light() >>> 4) * 16);
            glUniform3f(sectionOffset, (float) offset.x(), (float) offset.y(), (float) offset.z());
            instance.mesh().draw(0, instance.mesh().indices());
        }
    }
}
