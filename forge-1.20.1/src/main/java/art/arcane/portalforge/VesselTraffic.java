package art.arcane.portalforge;

import art.arcane.portalforge.VesselManifest.Body;
import art.arcane.portalforge.api.PortalFrame;
import dev.ryanhcode.sable.api.SubLevelHelper;
import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.forge.event.ForgeSablePostPhysicsTickEvent;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import org.joml.Quaterniond;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class VesselTraffic {
    private static final TicketType<ChunkPos> APPROACH = TicketType.create("optics_vessel", Comparator.comparingLong(ChunkPos::toLong), 40);
    private static final Map<ServerLevel, VesselTraffic> traffic = new IdentityHashMap<>();
    private final List<Joint> joints = new ArrayList<>();
    private final Map<UUID, PortalFrame> previous = new HashMap<>();
    private final Map<UUID, Passage> passages = new HashMap<>();
    private final Map<UUID, Body> shapes = new HashMap<>();
    private final Map<UUID, Integer> notices = new HashMap<>();
    private final ServerLevel level;
    private List<VesselGate> gates = List.of();
    private long revision = -1;
    private int tick = -1;

    private VesselTraffic(ServerLevel level) { this.level = level; }

    static void register(IEventBus bus) {
        bus.addListener((ForgeSablePostPhysicsTickEvent event) -> {
            var level = event.getPhysicsSystem().getLevel();
            traffic.computeIfAbsent(level, VesselTraffic::new).step();
        });
        bus.addListener((LevelEvent.Unload event) -> {
            if (event.getLevel() instanceof ServerLevel level) {
                traffic.remove(level);
                VesselSync.unload(level);
            }
        });
    }

    private record Joint(PhysicsPipelineBody first, PhysicsPipelineBody second, PhysicsConstraintHandle handle) {}
    private record Passage(UUID entry, UUID exit, PortalFrame mapping, int side, Set<UUID> group, boolean handedOff) {}
    private record Candidate(VesselGate gate, int side, VesselGate.Span before, VesselGate.Span after, double fraction) {}

    public static void joint(PhysicsPipelineBody first, PhysicsPipelineBody second, PhysicsConstraintHandle handle) {
        if (handle == null) return;
        var owner = first instanceof ServerSubLevel ? first : second;
        if (owner instanceof ServerSubLevel ship) traffic.computeIfAbsent(ship.getLevel(), VesselTraffic::new)
            .joints.add(new Joint(first, second, handle));
    }

    private void step() {
        var container = SubLevelContainer.getContainer(level);
        if (container == null) return;
        int now = level.getServer().getTickCount();
        var store = PortalStore.get(level.getServer());
        if (tick != now || revision != store.revision()) {
            tick = now;
            revision = store.revision();
            shapes.clear();
            gates = VesselGate.collect(level);
            joints.removeIf(joint -> !joint.handle.isValid());
            notices.values().removeIf(until -> until <= now);
        }
        if (gates.isEmpty() || container.getAllSubLevels().isEmpty()) {
            if (!passages.isEmpty()) VesselSync.finish(level, Map.of());
            previous.clear();
            passages.clear();
            return;
        }
        var active = new HashMap<UUID, VesselSync.Slice>();
        var seen = new HashSet<UUID>();
        var fleet = new HashMap<UUID, Body>();
        for (var ship : container.getAllSubLevels()) {
            if (ship.isRemoved()) continue;
            var body = Body.capture(ship, previous.get(ship.getUniqueId()));
            if (body == null) continue;
            fleet.put(body.id(), body);
            previous.put(body.id(), body.now());
        }
        previous.keySet().retainAll(fleet.keySet());
        for (var body : fleet.values()) {
            if (seen.contains(body.id())) continue;
            var box = ShipBox.world(body.bounds(), body.now());
            double reach = 12 + VesselTransfer.travel(body.before(), body.now(), body.bounds());
            if (!passages.containsKey(body.id()) && gates.stream().noneMatch(gate -> gate.source().near(box, reach))) continue;
            var group = new LinkedHashSet<UUID>();
            boolean free = collect(body.ship(), group);
            seen.addAll(group);
            if (!fleet.keySet().containsAll(group)) continue;
            var parts = new ArrayList<Body>();
            for (var id : group) {
                var member = fleet.get(id);
                var loaded = shapes.computeIfAbsent(id, ignored -> member.load());
                if (loaded != null) loaded = member.withShape(loaded);
                if (loaded != null) parts.add(loaded);
            }
            if (parts.size() != group.size()) continue;
            var passage = passages.get(body.id());
            if (passage != null && !passage.group.equals(group)) continue;
            var candidate = choose(parts, passage);
            if (candidate == null) continue;
            advance(parts, group, free, candidate, passage, active);
        }
        passages.keySet().retainAll(active.keySet());
        VesselSync.finish(level, active);
    }

    private boolean collect(ServerSubLevel root, Set<UUID> group) {
        var queue = new ArrayDeque<ServerSubLevel>();
        queue.add(root);
        boolean free = true;
        while (!queue.isEmpty()) {
            var ship = queue.removeFirst();
            if (!group.add(ship.getUniqueId())) continue;
            for (var member : SubLevelHelper.getConnectedChain(ship)) {
                if (member instanceof ServerSubLevel connected && !group.contains(connected.getUniqueId())) queue.add(connected);
            }
            for (var joint : joints) {
                if (joint.first != ship && joint.second != ship || !joint.handle.isValid()) continue;
                var other = joint.first == ship ? joint.second : joint.first;
                if (other instanceof ServerSubLevel connected) queue.add(connected);
                else free = false;
            }
        }
        return free;
    }

    private static VesselGate.Span span(VesselGate.Face face, List<Body> parts, boolean old) {
        VesselGate.Span result = null;
        for (var part : parts) {
            var frame = old ? part.before() : part.now();
            for (var solid : part.solids()) {
                var span = face.span(ShipBox.world(solid, frame));
                result = result == null ? span : result.union(span);
            }
        }
        return result;
    }

    private Candidate choose(List<Body> parts, Passage passage) {
        Candidate best = null;
        for (var gate : gates) {
            var face = gate.source();
            if (passage != null && (!passage.entry.equals(face.id) || !passage.exit.equals(gate.target().id)
                || !passage.mapping.equals(gate.mapping()))) continue;
            if (parts.stream().noneMatch(part -> face.aligned(ShipBox.world(part.bounds(), part.now()),
                    VesselTransfer.travel(part.before(), part.now(), part.bounds())))) continue;
            var previousSpan = span(face, parts, true);
            int side = passage != null ? passage.side : previousSpan.middle() < 0 ? -1 : 1;
            var before = previousSpan.sided(side);
            var after = span(face, parts, false).sided(side);
            if (after.min() > 12 || passage == null && after.min() >= before.min() - 1e-6) continue;
            if (passage != null && after.min() > .05 && after.min() >= before.min()) continue;
            double fraction = before.min() <= 0 ? 0 : before.min() / Math.max(1e-9, before.min() - after.min());
            if (best == null || fraction < best.fraction) best = new Candidate(gate, side, before, after, fraction);
        }
        return best;
    }

    private void advance(List<Body> parts, Set<UUID> group, boolean free, Candidate crossing, Passage passage,
                         Map<UUID, VesselSync.Slice> active) {
        var gate = crossing.gate;
        var normal = gate.source().normal.scale(crossing.side);
        var crew = VesselManifest.crew(level, parts);
        var mapping = gate.mapping();
        var focus = new ChunkPos(BlockPos.containing(gate.target().center));
        if (passage == null || tick % 10 == 0) level.getChunkSource().addRegionTicket(APPROACH, focus, 4, focus);
        if (crossing.after.min() > 5) {
            if (free && group.size() <= ShipTracking.MAX_SHIPS) mark(group, gate, crossing.side, false, active);
            return;
        }
        boolean started = passage != null && passage.handedOff;
        boolean handoff = crossing.before.handoff(crossing.after, started);
        boolean approaching = crossing.after.middle() < crossing.before.middle();
        if (crossing.after.min() < 2) crew.forEach(PortalBoarding::protect);
        if (!started || handoff) {
            String refusal = group.size() > ShipTracking.MAX_SHIPS ? "Too many coupled ships for a gate" :
                !free || tethered(group) ? "Release the external joint, dock or rope before crossing" : null;
            if (refusal == null && !VesselManifest.crewClear(level, gate, crew)) refusal = "No clearance for the crew at the exit";
            if (refusal == null) for (var body : parts) {
                if (!VesselTransfer.swept(gate, body.before(), body.now(), body.bounds(), body.solids(),
                    part -> VesselManifest.clear(level, part, group, crew))) {
                    refusal = "Hull does not fit, or exit is blocked or not loaded";
                    break;
                }
            }
            if (refusal != null) {
                if (approaching && crossing.after.min() <= .05) reject(parts, crew, normal, crossing.after.min(), refusal);
                return;
            }
        }
        if (handoff) {
            if (!transfer(parts, crew, mapping, null)) return;
            if (crossing.after.max() < 0) return;
            var reverse = VesselGate.between(gate.target(), gate.source());
            mark(group, reverse, -crossing.side, true, active);
        } else {
            mark(group, gate, crossing.side, started, active);
        }
    }

    private boolean tethered(Set<UUID> group) {
        for (var object : SubLevelContainer.getContainer(level).physicsSystem().getArbitraryObjects()) {
            if (!object.getClass().getName().equals("dev.simulated_team.simulated.content.blocks.rope.strand.server.ServerRopeStrand")) continue;
            try {
                var attachments = (Iterable<?>) object.getClass().getMethod("getAttachments").invoke(object);
                for (var attachment : attachments) {
                    if (group.contains(attachment.getClass().getMethod("subLevelID").invoke(attachment))) return true;
                }
            } catch (ReflectiveOperationException incompatible) {
                com.mojang.logging.LogUtils.getLogger().warn("Cannot inspect an active rope", incompatible);
                return true;
            }
        }
        return false;
    }

    private void mark(Set<UUID> group, VesselGate gate, int side, boolean handedOff, Map<UUID, VesselSync.Slice> active) {
        var passage = new Passage(gate.source().id, gate.target().id, gate.mapping(), side, Set.copyOf(group), handedOff);
        var slice = new VesselSync.Slice(gate.mapping(), gate.source().normal.scale(side));
        for (var id : group) {
            passages.put(id, passage);
            active.put(id, slice);
        }
    }

    private void reject(List<Body> parts, Set<Entity> crew, Vec3 normal, double depth, String reason) {
        var key = parts.get(0).id();
        if (notices.putIfAbsent(key, tick + 40) == null) {
            for (var entity : crew) if (entity instanceof ServerPlayer player) player.displayClientMessage(Component.literal(reason), true);
        }
        var offset = normal.scale(Math.max(0, .055 - depth));
        var correction = new PortalFrame(offset, new Quaterniond(), Vec3.ZERO, Vec3.ZERO, Vec3.ZERO);
        var ids = parts.stream().map(Body::id).collect(java.util.stream.Collectors.toSet());
        boolean safe = parts.stream().allMatch(part -> part.solids().stream().allMatch(solid -> VesselManifest.clear(level,
            ShipBox.world(solid, VesselGate.map(correction, part.now())), ids, crew)));
        if (safe) transfer(parts, crew, correction, normal);
        else for (var body : parts) {
            var velocity = body.now().linearPerTick();
            body.handle().addLinearAndAngularVelocity(VesselManifest.vector(VesselTransfer.clippedVelocity(velocity, normal).subtract(velocity)).mul(20),
                new org.joml.Vector3d());
        }
    }

    private boolean transfer(List<Body> parts, Set<Entity> crew, PortalFrame mapping, Vec3 stop) {
        var changes = new ArrayList<VesselTransfer.Change>();
        var destinations = new HashMap<UUID, PortalFrame>();
        for (var body : parts) {
            var mapped = VesselGate.map(mapping, body.now());
            if (stop != null) mapped = new PortalFrame(mapped.center(), mapped.rotation(), mapped.pivot(),
                VesselTransfer.clippedVelocity(mapped.linearPerTick(), stop), mapped.angularPerTick());
            destinations.put(body.id(), mapped);
            changes.add(new VesselManifest.Move(body, mapped, mapping));
        }
        var riders = crew.stream().map(entity -> VesselManifest.Rider.capture(entity, mapping)).toList();
        changes.addAll(riders);
        try {
            VesselTransfer.commit(changes);
        } catch (RuntimeException failed) {
            com.mojang.logging.LogUtils.getLogger().error("Vessel gate handoff failed; restored transit manifest", failed);
            return false;
        }
        previous.putAll(destinations);
        VesselSync.jump(level, parts, destinations, mapping, riders);
        for (var rider : riders) rider.notifyPlayer();
        return true;
    }
}
