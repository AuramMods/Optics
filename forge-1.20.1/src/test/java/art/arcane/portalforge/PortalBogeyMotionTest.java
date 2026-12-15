package art.arcane.portalforge;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PortalBogeyMotionTest {
    @Test void captureOnlyOnePosePerFrameThenFitDetachedVertices() {
        var samples = new PortalBogeyMotion.Samples();
        var budget = new PortalFrameBudget(() -> 0);
        var angles = new ArrayList<Integer>();
        for (int frame = 1; frame <= 5; frame++) {
            budget.begin(frame, 60);
            boolean finalPose = frame == 5;
            assertTrue(budget.run(PortalFrameBudget.Work.ACTOR, () ->
                assertEquals(finalPose, samples.capture(true, angle -> {
                    angles.add(angle);
                    return pose(angle);
                }))));
            assertFalse(budget.run(PortalFrameBudget.Work.ACTOR, () -> fail()));
        }
        assertEquals(List.of(0, 90, 180, 45, 225), angles);
        var mesh = samples.bake();
        assertTrue(mesh.animated());
        assertEquals(4 * PortalBogeyMotion.STRIDE, mesh.vertices().remaining());
        assertEquals(1.0F, mesh.vertices().getFloat(32), 0.0001F);
    }

    @Test void oldProviderEmptyStyleAndMismatchedPosesKeepRestMesh() {
        var stationary = new PortalBogeyMotion.Samples();
        assertTrue(stationary.capture(false, this::pose));
        assertFalse(stationary.bake().animated());
        var empty = new PortalBogeyMotion.Samples();
        assertTrue(empty.capture(true, angle -> ByteBuffer.allocate(0)));
        assertFalse(empty.bake().vertices().hasRemaining());
        var mismatched = new PortalBogeyMotion.Samples();
        for (int frame = 1; frame <= 5; frame++) {
            assertEquals(frame == 5, mismatched.capture(true, angle -> angle == 45 ? ByteBuffer.allocate(0) : pose(angle)));
        }
        var mesh = mismatched.bake();
        assertFalse(mesh.animated());
        assertEquals(pose(0), mesh.vertices());
    }

    private ByteBuffer pose(int angle) {
        return ByteBuffer.allocate(4 * PortalTerrainMesh.STRIDE).putFloat(0, (float) Math.sin(Math.toRadians(angle)));
    }
}
