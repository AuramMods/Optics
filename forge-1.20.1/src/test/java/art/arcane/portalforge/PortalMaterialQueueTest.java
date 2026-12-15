package art.arcane.portalforge;

import art.arcane.optics.stream.Brick;
import art.arcane.optics.stream.BrickCodec;
import art.arcane.optics.stream.ViewStreamLimits;
import java.nio.ShortBuffer;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PortalMaterialQueueTest {
    @Test void missingAirSolidAndNewSlotAreDistinct() {
        var queue = new PortalMaterialQueue();
        queue.set(13, null);
        assertEquals(-1, queue.next());
        for (var brick : new Brick[]{Brick.empty(0), Brick.single(0, 7), null}) {
            queue.set(13, brick);
            assertEquals(13, queue.next());
            queue.complete(13);
            assertEquals(-1, queue.next());
        }
        queue.set(13, Brick.single(0, 3));
        queue.complete(13);
        queue.set(13, Brick.empty(0));
        queue.set(13, Brick.single(0, 3));
        assertEquals(-1, queue.next());
        var reused = new PortalMaterialQueue();
        reused.set(13, Brick.single(0, 3));
        assertEquals(13, reused.next());
    }

    @Test void continuousEditsCannotStarveOtherSlots() {
        var queue = new PortalMaterialQueue();
        for (int slot = 0; slot < 27; slot++) queue.set(slot, Brick.empty(0));
        for (int step = 0; step < 27; step++) {
            queue.set(13, Brick.single(0, step + 1));
            assertEquals((13 + step) % 27, queue.next());
            queue.complete(queue.next());
        }
        assertEquals(13, queue.next());
        assertEquals(27, queue.brick(13).singlePaletteId());
    }

    @Test void convertsPaletteOnceAndTransposesBrickToTexture() {
        int[] source = new int[4096];
        source[ViewStreamLimits.brickCellIndex(3, 5, 7)] = 55;
        var lookups = new AtomicInteger();
        var cells = ShortBuffer.allocate(4096);
        PortalMaterialQueue.convert(BrickCodec.pack(0, source), id -> {
            lookups.incrementAndGet();
            return id + 1;
        }, new short[4096], cells);
        assertEquals(2, lookups.get());
        assertEquals(56, cells.get(3 + 16 * 5 + 256 * 7));
        assertEquals(1, cells.get(3 + 16 * 7 + 256 * 5));
    }
}
