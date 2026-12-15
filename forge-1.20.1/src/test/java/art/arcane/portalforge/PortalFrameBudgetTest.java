package art.arcane.portalforge;

import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicLong;
import static art.arcane.portalforge.PortalFrameBudget.Work.*;
import static org.junit.jupiter.api.Assertions.*;

class PortalFrameBudgetTest {
    private final AtomicLong time = new AtomicLong();
    private final PortalFrameBudget budget = new PortalFrameBudget(time::get);

    @Test void sharedAcrossViewsAndHooks() {
        budget.begin(1, 60);
        assertTrue(budget.run(MASK, () -> time.addAndGet(1)));
        budget.begin(1, 60);
        assertFalse(budget.run(VOXY, () -> fail()));
        assertTrue(budget.take(MESH, PortalFrameBudget.UPLOAD));
        budget.finish();
        assertFalse(budget.take(MATERIAL, 8192));
        assertTrue(budget.run(MESH, () -> time.addAndGet(1_000_000)));
        assertFalse(budget.take(MESH, 0));
    }

    @Test void backoffAndAgingGuaranteeProgressDespiteSlowFrames() {
        int[] counts = new int[PortalFrameBudget.Work.values().length];
        for (int frame = 0; frame < 100; frame++) {
            time.addAndGet(70_000_000);
            budget.begin(frame, 60);
            for (var work : PortalFrameBudget.Work.values()) {
                if (budget.run(work, () -> time.addAndGet(250_000))) counts[work.ordinal()]++;
            }
        }
        for (int count : counts) assertTrue(count >= 6 && count <= 10);
    }

    @Test void cancelledRequestCannotBlockNextFrameIndefinitely() {
        budget.begin(1, 60);
        assertTrue(budget.run(SHADOW, () -> {}));
        assertFalse(budget.take(CAPTURE, 0));
        budget.begin(2, 60);
        assertFalse(budget.take(MESH, 0));
        budget.begin(3, 60);
        assertTrue(budget.take(MESH, 0));
        budget.finish();
        for (int index = 0; index < 2; index++) {
            assertTrue(budget.take(MATERIAL, 8192));
            budget.finish();
        }
        assertFalse(budget.take(MATERIAL, 8192));
    }
}
