package art.arcane.portalforge;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PortalMeshTransferTest {
    private final PortalFrameBudget budget = new PortalFrameBudget(() -> 0);
    private final PortalMeshTransfer<ByteBuffer> transfer = new PortalMeshTransfer<>();

    @Test void denseUploadPreservesOffsetsAndCannotPublishPartialData() {
        var data = ByteBuffer.allocate(3 * PortalFrameBudget.UPLOAD + 128);
        for (int index = 0; index < data.capacity(); index++) data.put(index, (byte) (index % 113));
        for (int frame = 1; frame <= 3; frame++) {
            budget.begin(frame, 60);
            assertFalse(transfer.advance(budget, data, ByteBuffer::allocate, ByteBuffer::put));
            assertEquals(frame * PortalFrameBudget.UPLOAD, data.position());
            assertThrows(IllegalStateException.class, transfer::publish);
        }
        budget.begin(4, 60);
        assertTrue(transfer.advance(budget, data, ByteBuffer::allocate, ByteBuffer::put));
        assertArrayEquals(data.array(), transfer.publish().array());
        transfer.discard(unused -> fail());
    }

    @Test void removalAndReloadReleaseOnlyUnpublishedStorage() {
        var released = new AtomicInteger();
        for (int frame = 0; frame < 2; frame++) {
            budget.begin(frame, 60);
            var data = ByteBuffer.allocate(PortalFrameBudget.UPLOAD + 128);
            assertFalse(transfer.advance(budget, data, ByteBuffer::allocate, ByteBuffer::put));
            assertEquals(data.capacity(), transfer.bytes(ByteBuffer::capacity));
            transfer.discard(buffer -> released.incrementAndGet());
            transfer.discard(buffer -> fail());
            assertEquals(0, transfer.bytes(ByteBuffer::capacity));
            assertThrows(IllegalStateException.class, transfer::publish);
        }
        assertEquals(2, released.get());
    }
}
