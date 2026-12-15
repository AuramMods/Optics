package art.arcane.portalforge;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PortalMeshQueueTest {
    private final PortalMeshQueue<Integer> queue = new PortalMeshQueue<>();

    @Test void prioritizeCentersButAgeNestedWork() {
        for (int index = 3; index >= 0; index--) queue.changed(index, true, 0);
        assertEquals(0, queue.poll(0, rank -> rank));
        assertEquals(1, queue.poll(0, rank -> rank));
        queue.changed(0, true, 800_000_000L);
        assertEquals(2, queue.poll(800_000_000L, rank -> rank));
        assertEquals(3, queue.poll(800_000_000L, rank -> rank));
        assertEquals(0, queue.poll(800_000_000L, rank -> rank));
    }

    @Test void coalescesHaloEditsButBoundsDelay() {
        for (int burst = 0; burst < 4; burst++) {
            long now = burst * 100_000_000L;
            queue.changed(1, false, now);
            assertNull(queue.poll(now, rank -> rank));
        }
        assertEquals(1, queue.size());
        assertEquals(1, queue.poll(400_000_000L, rank -> rank));
        queue.changed(2, false, 0);
        queue.changed(2, true, 1);
        queue.changed(2, false, 2);
        assertEquals(2, queue.poll(2, rank -> rank));
    }

    @Test void removalAndReloadCancelDeferredTickets() {
        queue.changed(1, true, 0);
        queue.changed(2, false, 0);
        queue.remove(1);
        assertNull(queue.poll(0, rank -> rank));
        queue.clear();
        assertNull(queue.poll(Long.MAX_VALUE, rank -> rank));
    }
}
