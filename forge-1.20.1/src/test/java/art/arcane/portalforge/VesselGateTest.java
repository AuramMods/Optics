package art.arcane.portalforge;

import art.arcane.optics.shape.FitMode;
import art.arcane.optics.shape.PlaneShape;
import art.arcane.optics.shape.Shapes;
import art.arcane.portalforge.api.PortalFrame;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class VesselGateTest {
    private static final AABB HULL = new AABB(-2, -1, -6, 2, 1, 6);
    private static final VesselGate.Face ENTRY = face(BlockPos.ZERO, Direction.SOUTH, PlaneShape.full(16, 16));
    private static final VesselGate.Face EXIT = face(new BlockPos(8000, 140, 32), Direction.WEST, PlaneShape.full(16, 16));
    private static final VesselGate GATE = VesselGate.between(ENTRY, EXIT);

    private static VesselGate.Face face(BlockPos origin, Direction direction, PlaneShape shape) {
        var opening = new PortalPair.Opening(ResourceLocation.tryParse("minecraft:overworld"), origin, direction, 16, 16);
        var end = new PortalPair.End(UUID.randomUUID(), opening);
        return new VesselGate.Face(end, PortalPose.of(end, 0), shape, null);
    }

    private static PortalFrame body(double depth) {
        return new PortalFrame(ENTRY.center.add(.25, -.5, depth), new Quaterniond().rotationYXZ(.15, -.12, .07),
            new Vec3(.2, -.3, .4), new Vec3(0, 0, -2), new Vec3(.01, .03, -.04));
    }

    @Test
    void rigidTransferPreservesPivotAndVelocityAtEverySeatInBothDirections() {
        var pose = body(-.13);
        var mapped = VesselGate.map(GATE.mapping(), pose);
        assertEquals(pose.pivot(), mapped.pivot());
        assertEquals(0, GATE.mapping().world(ENTRY.center).distanceTo(EXIT.center), 1e-8);
        assertEquals(0, GATE.mapping().worldVector(ENTRY.normal).distanceTo(EXIT.normal), 1e-8);
        var back = VesselGate.map(VesselGate.between(EXIT, ENTRY).mapping(), mapped);
        for (var seat : List.of(new Vec3(2, 1, -6), new Vec3(-2, 0, 6), Vec3.ZERO)) {
            assertEquals(0, pose.world(seat).distanceTo(back.world(seat)), 1e-8);
            assertEquals(0, mapped.world(seat).distanceTo(GATE.mapping().world(pose.world(seat))), 1e-8);
            assertEquals(0, mapped.velocityAt(mapped.world(seat)).distanceTo(
                GATE.mapping().worldVector(pose.velocityAt(pose.world(seat)))), 1e-8);
        }
    }

    @Test
    void complementaryCutsKeepEveryPointOnTheSameSideOfTheHandoff() {
        var id = UUID.randomUUID();
        var storage = new Vec3(-24_000_000, -32, 24_000_000);
        var slice = new VesselSync.Slice(GATE.mapping(), ENTRY.normal);
        var reverse = slice.reverse();
        var returnGate = VesselGate.between(EXIT, ENTRY).mapping();
        assertEquals(0, returnGate.world(Vec3.ZERO).distanceTo(reverse.mapping().world(Vec3.ZERO)), 1e-8);
        var world = ResourceLocation.tryParse("minecraft:overworld");
        for (int frame = -200; frame <= 200; frame++) {
            var hull = new ClientShips.Hull(id, world, storage, body(frame * .045));
            assertEquals(List.of(hull), hull.split(null));
            var pieces = hull.split(slice);
            var returned = pieces.get(1).split(reverse);
            for (double depth : new double[]{-6, -2, 0, 2, 6}) {
                var point = storage.add(1, .5, depth);
                var stern = pieces.get(0).point(point);
                var bow = pieces.get(1).point(point);
                double distance = pieces.get(0).cut().distance(stern);
                assertEquals(-distance, pieces.get(1).cut().distance(bow), 1e-9);
                assertEquals(0, returned.get(1).point(point).distanceTo(stern), 1e-9);
                assertEquals(distance, returned.get(1).cut().distance(stern), 1e-9);
                assertEquals(0, returned.get(0).point(point).distanceTo(bow), 1e-9);
                var normal = hull.frame().localVector(ENTRY.normal);
                assertEquals(distance, pieces.get(0).cut().distance(hull.point(storage)) + normal.dot(point.subtract(storage)), 1e-9);
            }
        }
    }

    @Test
    void clippedCrewQuadsInterpolateTexturesAndUseTheCameraRelativePlane() {
        var view = new org.joml.Matrix4f().translate(.4f, -.01f, .6f).rotateY(.63f);
        var camera = new Vec3(24_000_000, 105, -22_000_000);
        var cut = new ClientShips.Cut(camera.add(.5, 1, 1), new Vec3(1, 0, 0));
        var emitted = new ArrayList<Float>();
        var vertex = com.mojang.blaze3d.vertex.VertexConsumer.class;
        var target = (com.mojang.blaze3d.vertex.VertexConsumer) java.lang.reflect.Proxy.newProxyInstance(vertex.getClassLoader(),
            new Class<?>[]{vertex}, (proxy, method, args) -> {
                if (method.getName().equals("vertex") && args.length == 14) emitted.add((float) args[7]);
                return null;
            });
        var quads = new VesselQuads(target, VesselQuads.plane(cut, camera, view));
        for (var corner : List.of(new Vec3(0, 0, 0), new Vec3(1, 0, 0), new Vec3(1, 1, 0), new Vec3(0, 1, 0))) {
            var point = view.transformPosition(new org.joml.Vector3f((float) corner.x, (float) corner.y, 0));
            quads.vertex(point.x, point.y, point.z).uv((float) corner.x, (float) corner.y).endVertex();
        }
        assertEquals(4, emitted.size());
        assertEquals(.5, emitted.get(0), 1e-5);
        assertEquals(1, emitted.get(1), 1e-5);
        assertEquals(1, emitted.get(2), 1e-5);
        assertEquals(.5, emitted.get(3), 1e-5);
    }

    @Test
    void wrapsOnlyChunkProgramsOnceForVanillaAndIris() {
        for (var prefix : List.of("", "iris_")) {
            var source = List.of("#version 150\nin vec3 " + prefix + "Position;\nuniform vec3 " + prefix + "ChunkOffset;",
                "void main(void) { gl_Position=vec4(" + prefix + "Position + " + prefix + "ChunkOffset, 1.0); }");
            var patched = VesselShader.withCut(source);
            assertTrue(patched.get(0).contains("gl_ClipDistance[0] = dot(vec4(" + prefix + "Position, 1.0), opticsVesselCut)"));
            assertSame(patched, VesselShader.withCut(patched));
        }
        var ordinary = List.of("in vec3 Position; void main(){ gl_Position=vec4(Position,1); }");
        assertSame(ordinary, VesselShader.withCut(ordinary));
    }

    @Test
    void transitPacketsFenceReorderedNativeSnapshotsAndPreserveTheCut() {
        var id = UUID.randomUUID();
        var slice = new VesselSync.Slice(GATE.mapping(), ENTRY.normal);
        var buffer = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try {
            var state = new VesselSync.State(41, Map.of(id, slice));
            state.write(buffer);
            assertEquals(state, VesselSync.State.read(buffer));
            var start = body(.025);
            var end = VesselGate.map(GATE.mapping(), start);
            var packet = new VesselSync.Jump(42, ResourceLocation.tryParse("minecraft:overworld"), 203, Map.of(id, end),
                List.of(3, 4), GATE.mapping());
            packet.write(buffer);
            assertEquals(packet, VesselSync.Jump.read(buffer));
            var order = new ClientTransit.Order();
            assertTrue(order.accept(state.sequence()));
            assertFalse(order.snapshot(id, 203, end.center(), start.center(), slice));
            assertTrue(order.accept(packet.sequence()));
            order.jump(id, packet.tick());
            assertFalse(order.accept(state.sequence()));
            assertFalse(order.snapshot(id, 201, start.center(), end.center(), null));
            assertFalse(order.snapshot(id, 203, start.center(), end.center(), null));
            assertTrue(order.snapshot(id, 205, end.center(), end.center(), null));
            assertFalse(order.snapshot(id, 204, end.center(), end.center(), null));
            order.remove(id);
            assertTrue(order.snapshot(id, 1, start.center(), start.center(), null));
            assertTrue(order.snapshot(UUID.randomUUID(), 200, start.center(), start.center(), null));
        } finally {
            buffer.release();
        }
    }

    @Test
    void sweptClearanceRejectsAnIntermediateBlockAndApertureHoles() {
        var before = body(12);
        var after = body(-12);
        assertTrue(VesselTransfer.swept(GATE, before, after, HULL, List.of(HULL), part -> true));
        var obstacle = AABB.ofSize(EXIT.center, 1, 1, 1);
        assertFalse(VesselTransfer.swept(GATE, before, after, HULL, List.of(HULL), part -> !part.intersects(obstacle)));
        assertFalse(GATE.fits(before, HULL.move(7, 0, 0)));
        var ring = face(BlockPos.ZERO, Direction.SOUTH, PlaneShape.fit(Shapes.ring(1, .05), FitMode.STRETCH, 16, 16));
        assertFalse(VesselGate.between(ring, EXIT).fits(before, HULL));
        assertTrue(VesselGate.between(ring, EXIT).fits(before, new AABB(3, 0, -1, 4, 1, 1)));
        assertFalse(GATE.fits(before, HULL.inflate(10)));
    }

    @Test
    void reversalWithdrawsTheBowAndHighSpeedCrossingHandsOffOnce() {
        var approach = ENTRY.span(ShipBox.world(HULL, body(10)));
        var contact = ENTRY.span(ShipBox.world(HULL, body(4)));
        var through = ENTRY.span(ShipBox.world(HULL, body(-12)));
        assertTrue(approach.enters(contact));
        assertTrue(contact.straddles());
        assertFalse(contact.handoff(approach, false));
        assertTrue(approach.handoff(through, false));
        assertFalse(through.sided(-1).handoff(through.sided(-1), true));
        assertFalse(new VesselGate.Span(-1, 1).handoff(new VesselGate.Span(-1.05, .95), true));
        assertTrue(new VesselGate.Span(-1.05, .95).handoff(new VesselGate.Span(-1.2, .8), true));
        assertEquals(new Vec3(.1, -.2, 0), VesselTransfer.clippedVelocity(new Vec3(.1, -.2, -4), ENTRY.normal));
    }

    @Test
    void rollbackRestoresThePartiallyWrittenBodyAndPriorCrewInReverseOrder() {
        var records = new ArrayList<Integer>();
        record Write(int id, List<Integer> records) implements VesselTransfer.Change {
            public void apply() { records.add(id); if (id == 3) throw new IllegalStateException(); }
            public void restore() { records.add(-id); }
        }
        assertThrows(IllegalStateException.class, () -> VesselTransfer.commit(List.of(new Write(1, records),
            new Write(2, records), new Write(3, records), new Write(4, records))));
        assertEquals(List.of(1, 2, 3, -3, -2, -1), records);
    }
}
