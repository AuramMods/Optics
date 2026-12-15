package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalFrame;
import art.arcane.portalforge.api.PortalMotion;
import art.arcane.portalforge.api.PortalMount;
import art.arcane.portalforge.api.PortalPlacement;
import art.arcane.portalforge.api.PortalSweep;
import net.minecraft.world.phys.AABB;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PortalFrameTest {
    private static final PortalMount MOUNT = new PortalMount(UUID.randomUUID(), new BlockPos(3, 69, -4));
    private static final PortalPair.End BASE = end(new BlockPos(115, 64, 982), null);
    private static final PortalPair.End CABIN = end(new BlockPos(3, 70, -4), MOUNT);

    private static PortalPair.End end(BlockPos origin, PortalMount mount) {
        return new PortalPair.End(UUID.randomUUID(), new PortalPair.Opening(ResourceLocation.tryParse("minecraft:overworld"), origin,
            Direction.SOUTH, 3, 4, mount), PortalMotion.hold(new PortalPlacement(.3, -.1, .15, 12, 5, -13)));
    }

    private static PortalFrame flight(double tick) {
        var pivot = new Vec3(2 + Math.sin(tick * .07), 68, -1);
        var rotation = new Quaterniond().rotationYXZ(.018 * tick, .3 * Math.sin(.04 * tick), .4 * Math.cos(.05 * tick));
        return new PortalFrame(new Vec3(24_000_000 + tick, 96, -23_000_000), rotation,
            pivot, new Vec3(1, 0, 0), new Vec3(.01, .018, -.02));
    }

    private static PortalPose.Link link(PortalPair.End entry, PortalFrame from, PortalPair.End exit, PortalFrame to) {
        return PortalPose.link(entry, PortalPose.of(entry, 0, from), exit, PortalPose.of(exit, 0, to), true);
    }

    @Test
    void oneMinuteOfNativeTrackingDoesNotRepublishHullOrApertureOnMotion() {
        var mesh = ShipTracking.mesh(MOUNT.vessel());
        var root = new PortalViews.Root(BASE, CABIN, true);
        var inputs = new PortalSection[27];
        var origin = new BlockPos(24_000_000, 0, -23_000_000);
        var local = java.util.Collections.<net.minecraft.server.level.ServerLevel>singletonList(null);
        int batches = 0, changes = 0, rebuilds = 0;
        var buffer = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try {
            for (int tick = 1; tick <= 1200; tick++) {
                var pose = flight(tick);
                var view = ShipAnchors.sample(root, (world, id) -> pose);
                assertEquals(CABIN.opening(), view.target().opening());
                if (ShipTracking.due(tick, null, local)) {
                    var sample = new ShipTracking.Sample(MOUNT.vessel(), CABIN.opening().dimension(), origin, null);
                    new ShipTracking.Batch(tick, tick, java.util.List.of(sample)).write(buffer);
                    assertTrue(buffer.readableBytes() < 64);
                    buffer.clear();
                    batches++;
                }
                var next = inputs.clone();
                for (int index = 12; index <= 14; index++) {
                    var key = new PortalSection.Key(mesh, net.minecraft.core.SectionPos.asLong(origin.offset(index * 16, 0, 0)));
                    var brick = art.arcane.optics.stream.Brick.single(0, index == 13 && tick >= 600 ? 2 : 1);
                    next[index] = PortalSection.refresh(inputs[index], key, changes + 1, brick);
                    if (next[index] != inputs[index]) {
                        next[index].write(buffer);
                        assertTrue(buffer.readableBytes() > 0);
                        buffer.clear();
                        changes++;
                    }
                }
                if (!PortalSection.sameInputs(inputs, next)) rebuilds++;
                inputs = next;
            }
            assertEquals(60, batches);
            assertEquals(4, changes);
            assertEquals(2, rebuilds);
            assertTrue(ClientShips.ships().isEmpty());
            ClientShips.ships().put(mesh, new ClientShips.Hull(MOUNT.vessel(), CABIN.opening().dimension(), Vec3.ZERO, flight(1200)));
            ClientTransit.untrack(MOUNT.vessel());
            assertTrue(ClientShips.ships().isEmpty());
        } finally {
            buffer.release();
        }
    }

    @Test
    void commonPortalEntryPointsLinkWithoutSableOrClientClasses() throws Exception {
        var source = PortalPose.class.getProtectionDomain().getCodeSource().getLocation();
        try (var isolated = new java.net.URLClassLoader(new java.net.URL[]{source}, getClass().getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("dev.ryanhcode.sable.") || name.startsWith("net.minecraft.client.")
                    || name.startsWith("net.irisshaders.") || name.startsWith("dev.portalix.")) throw new ClassNotFoundException(name);
                if (!name.startsWith("art.arcane.portalforge.")) return super.loadClass(name, resolve);
                var loaded = findLoadedClass(name);
                if (loaded == null) loaded = findClass(name);
                if (resolve) resolveClass(loaded);
                return loaded;
            }
        }) {
            for (var name : java.util.List.of("OpticsPortals", "api.PortalShips", "PortalTraversal", "PortalServiceImpl",
                "ShipTracking", "PortalViews", "VesselSync", "PortalBoarding", "ShipAnchors", "PortalWorkshop")) {
                var type = isolated.loadClass("art.arcane.portalforge." + name);
                type.getDeclaredConstructors();
                type.getDeclaredFields();
                type.getDeclaredMethods();
            }
        }
    }

    @Test
    void remoteFleetPacketsRemainBoundedAndLateSamplesCannotRewindTheCabin() {
        var timeline = new ClientShips.Timeline();
        var storage = new BlockPos(24_000_000, 0, -23_000_000);
        var buffer = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try {
            for (int tick = 1; tick <= 1200; tick++) {
                var sample = new ShipTracking.Sample(MOUNT.vessel(), CABIN.opening().dimension(), storage, flight(tick));
                var packet = new ShipTracking.Batch(tick, tick, java.util.List.of(sample));
                packet.write(buffer);
                assertTrue(buffer.readableBytes() < 200);
                var decoded = ShipTracking.Batch.read(buffer);
                assertEquals(packet, decoded);
                assertTrue(timeline.receive(decoded, tick));
                assertFalse(timeline.receive(new ShipTracking.Batch(tick - 1, tick, java.util.List.of()), tick));
                var frame = timeline.at(sample, tick + .5);
                var hull = new ClientShips.Hull(sample.id(), sample.world(), Vec3.atLowerCornerOf(storage), frame);
                var fiducial = new Vec3(6, 73, 5);
                assertTrue(frame.local(hull.point(hull.origin().add(fiducial))).distanceTo(fiducial) < 1e-7);
                var vector = new Vector3d(12, 5, 7);
                assertTrue(new Quaterniond().set(hull.rotation()).transform(new Vector3d(vector))
                    .distance(frame.rotation().transform(vector)) < 1e-5);
                buffer.clear();
            }
            assertTrue(timeline.receive(new ShipTracking.Batch(1201, 1201, java.util.List.of()), 1201));
            timeline.clear();
            assertTrue(timeline.receive(new ShipTracking.Batch(1, 1, java.util.List.of()), 1));
        } finally {
            buffer.release();
        }
    }

    @Test
    void wireCarriesAnchorsButNeverSampledMovement() {
        var root = new PortalViews.Root(BASE, CABIN, true);
        assertFalse(PortalViews.Format.WORKSHOP.accepts(root));
        assertTrue(PortalViews.Format.SHIP.accepts(root));
        assertNull(ShipAnchors.sample(root, (dimension, id) -> null));
        var buffer = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try {
            for (int tick = 0; tick < 120; tick++) {
                var frame = flight(tick);
                var view = ShipAnchors.sample(root, (dimension, id) -> frame);
                assertSame(frame, view.target().frame());
                assertSame(BASE, view.source());
                PortalViews.Snapshot.writeLink(buffer, view, PortalViews.Format.SHIP);
                assertEquals(root, PortalViews.Snapshot.readLink(buffer, PortalViews.Format.SHIP));
                assertEquals(0, buffer.readableBytes());
            }
            var fixed = new PortalViews.Root(BASE, end(new BlockPos(3, 99, 0), null), false);
            for (var format : PortalViews.Format.values()) {
                if (!format.accepts(fixed)) continue;
                PortalViews.Snapshot.writeLink(buffer, fixed, format);
                assertEquals(fixed, PortalViews.Snapshot.readLink(buffer, format));
                assertEquals(0, buffer.readableBytes());
            }
        } finally {
            buffer.release();
        }
    }

    @Test
    void splitAndDisassemblyRemapSupportAndPoseTogether() {
        var old = new art.arcane.portalforge.api.PortalShips.Ship(MOUNT.vessel(), new BlockPos(24000000, 0, -23000000),
            flight(0), flight(1));
        var support = old.storage(MOUNT.support());
        var destination = new BlockPos(23, 44, 51);
        for (var rotation : net.minecraft.world.level.block.Rotation.values()) {
            var event = new art.arcane.portalforge.api.PortalShipMove(null, java.util.Set.of(support),
                pos -> pos.subtract(support).rotate(rotation).offset(destination), rotation);
            var next = ShipAnchors.remap(event, CABIN, old, null, destination);
            assertNull(next.opening().mount());
            assertEquals(CABIN.id(), next.id());
            var before = PortalPose.of(CABIN, 0);
            var after = PortalPose.of(next, 0);
            var center = event.point(support, old.storage(new Vec3(before.center.x, before.center.y, before.center.z)));
            assertTrue(after.center.distance(center.x, center.y, center.z) < 1e-7);
            assertTrue(event.orientation().transform(new Vector3d(before.normal)).distance(after.normal) < 1e-8);
            var newHost = new art.arcane.portalforge.api.PortalShips.Ship(UUID.randomUUID(), destination, flight(0), flight(1));
            var split = ShipAnchors.remap(event, CABIN, old, newHost, destination);
            assertEquals(new PortalMount(newHost.id(), BlockPos.ZERO), split.opening().mount());
        }
    }

    @Test
    void cabinIsStableButTheTerrainMovesAndTheEyeHasParallax() {
        var eye = new Vec3(116, 66, 984);
        var reference = link(BASE, null, CABIN, null).point(eye.x, eye.y, eye.z);
        double sharedPeak = 0, stalePeak = 0;
        var marker = new Vector3d(24_000_023, 82, -23_000_015);
        var first = flight(0).matrix().invert().transformPosition(new Vector3d(marker));
        for (int sample = 0; sample < 600; sample++) {
            int tick = sample / 3;
            var frame = flight(tick).interpolate(flight(tick + 1), sample % 3 / 3.0);
            var through = link(BASE, null, CABIN, frame);
            var virtualEye = through.point(eye.x, eye.y, eye.z);
            var cabinEye = frame.matrix().invert().transformPosition(new Vector3d(virtualEye));
            sharedPeak = Math.max(sharedPeak, reference.distance(cabinEye));
            var stale = flight(tick).matrix().invert().transformPosition(new Vector3d(virtualEye));
            stalePeak = Math.max(stalePeak, reference.distance(stale));
            assertEquals(.23, virtualEye.distance(through.point(eye.x + .23, eye.y, eye.z)), 1e-6);
            var back = link(CABIN, frame, BASE, null).point(virtualEye.x, virtualEye.y, virtualEye.z);
            assertEquals(0, back.distance(eye.x, eye.y, eye.z), 1e-6);
            if (sample == 599) assertTrue(first.distance(frame.matrix().invert().transformPosition(marker)) > 100);
        }
        assertTrue(sharedPeak < 1e-6, () -> "Cabin drift exceeds tolerance");
        assertTrue(stalePeak > .5);
        System.out.printf("600 frames: shared peak %.9g blocks, tick-only peak %.9g blocks%n", sharedPeak, stalePeak);
    }

    @Test
    void independentShipsAndSameShipCancelPointVelocityExactlyOnce() {
        var entry = flight(44);
        var position = entry.world(new Vec3(4, 71, -4));
        assertNotEquals(entry.linearPerTick(), entry.velocityAt(position));
        for (var destination : new PortalFrame[]{entry, flight(121)}) {
            var through = link(CABIN, entry, BASE, destination);
            var mapped = through.point(position.x, position.y, position.z);
            var landing = new Vec3(mapped.x, mapped.y, mapped.z);
            assertEquals(0, destination.velocityAt(landing).distanceTo(through.velocity(position,
                entry.velocityAt(position), entry, destination)), 1e-7);
            var jump = entry.velocityAt(position).add(.1, .42, -.03);
            var reverse = link(BASE, destination, CABIN, entry);
            var result = reverse.velocity(landing, through.velocity(position, jump, entry, destination), destination, entry);
            assertEquals(0, result.distanceTo(jump), 1e-7);
        }
    }

    @Test
    void stationarySubjectSeesTranslationAndMidTurnContacts() {
        var still = new PortalFrame(Vec3.ZERO, new Quaterniond(), Vec3.ZERO, Vec3.ZERO, Vec3.ZERO);
        var moving = new PortalFrame(new Vec3(0, 0, 8), new Quaterniond(), Vec3.ZERO, new Vec3(0, 0, 8), Vec3.ZERO);
        var feet = new Vec3(.25, .5, 4);
        var path = new PortalSweep(still, moving, feet, feet);
        assertEquals(4, path.at(0).z - moving.center().z, 1e-9);
        assertEquals(-4, path.at(path.steps()).z - moving.center().z, 1e-9);
        var turn = new PortalFrame(Vec3.ZERO, new Quaterniond().rotationY(Math.PI), Vec3.ZERO, Vec3.ZERO, Vec3.ZERO);
        var fixed = new Vec3(5, 0, 0);
        var arc = new PortalSweep(still, turn, fixed, fixed);
        assertTrue(arc.steps() > 8);
        assertTrue(turn.local(arc.at(0)).z < 4 && turn.local(arc.at(arc.steps())).z < 4);
        assertTrue(turn.local(arc.at(arc.steps() / 2)).z > 4.95);
        assertEquals(1, arc.fraction(arc.steps(), 1));
    }

    @Test
    void rotatedHullDoesNotObstructEmptyCornersOfBroadPhase() {
        var frame = new PortalFrame(Vec3.ZERO, new Quaterniond().rotationY(Math.PI / 4), Vec3.ZERO, Vec3.ZERO, Vec3.ZERO);
        var hull = ShipBox.world(new AABB(-4, -1, -.5, 4, 1, .5), frame);
        var corner = AABB.ofSize(new Vec3(2, 0, 2), .6, 2, .6);
        assertTrue(hull.bounds().intersects(corner));
        assertFalse(hull.intersects(corner));
        assertTrue(hull.intersects(corner.move(0, 0, -4)));
        assertFalse(hull.intersects(corner.move(0, 2, -4)));
    }

    @Test
    void oldSavesStayFixedAndNewOnesKeepLocalSupportAndIdentity() {
        assertFalse(BASE.save().contains("mount"));
        assertEquals(BASE, PortalPair.End.load(BASE.save()));
        assertEquals(CABIN, PortalPair.End.load(CABIN.save()));
        var broken = CABIN.save();
        broken.getCompound("mount").remove("support");
        assertThrows(IllegalArgumentException.class, () -> PortalPair.End.load(broken));
    }
}
