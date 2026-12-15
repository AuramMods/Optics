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
