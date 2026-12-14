package art.arcane.optics.render;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PortalRefreshClockTest {
    @Test void checkingTheWispBeforeTerrainDoesNotAdvanceTheCaptureClock() {
        for (int interval : new int[]{1, 2, 3}) {
            var clock = new PortalRefreshClock();
            for (int frame = 0; frame < 120; frame++) {
                long nanos = Math.round(frame * 1e9 / 60);
                boolean animate = clock.due(frame, nanos, 1.0 / interval, 30);
                boolean capture = clock.due(frame, nanos, 1.0 / interval, 30);
                assertEquals(frame % Math.max(2, interval) == 0, animate);
                assertEquals(animate, capture);
                if (capture) clock.publish(frame);
            }
        }
    }

    @Test void thirtyHzAtMultipleGameRates() {
        for (int fps : new int[]{40, 60, 144}) {
            var clock = new PortalRefreshClock();
            int count = 0;
            for (int i = 0; i < fps * 2; i++) {
                if (clock.due(i, Math.round(i * 1e9 / fps), 1, 30)) {
                    clock.publish(i);
                    assertFalse(clock.due(i, Math.round(i * 1e9 / fps), 1, 30));
                    count++;
                }
                if (fps == 40 && i % 4 == 3) assertEquals(3 * (i + 1) / 4, count);
            }
            assertEquals(60, count);
        }
    }

    @Test void frozenSubtreeRetainsPresentationCreditAcrossGaps() {
        var outer = new PortalRefreshClock();
        var inner = new PortalRefreshClock();
        var direct = new PortalRefreshClock();
        int children = 0, standalone = 0;
        long nanos = 0;
        for (int f = 0; f < 120; f++) {
            nanos += f % 3 == 0 ? 42_000_000 : 7_000_000;
            if (outer.due(f, nanos, 0.5, Double.POSITIVE_INFINITY)) {
                outer.publish(f);
                assertTrue(inner.due(f, nanos, 0.5, Double.POSITIVE_INFINITY));
                inner.publish(f);
                children++;
            }
            if (direct.due(f, nanos, 0.75, Double.POSITIVE_INFINITY)) {
                direct.publish(f);
                standalone++;
            }
        }
        assertEquals(60, children);
        assertEquals(90, standalone);
    }

    @Test void longStallDoesNotCreateBacklog() {
        var clock = new PortalRefreshClock();
        assertTrue(clock.due(0, 0, 1, 30));
        clock.publish(0);
        assertTrue(clock.due(1, 5_000_000_000L, 1, 30));
        clock.publish(1);
        assertFalse(clock.due(2, 5_007_000_000L, 1, 30));
    }

    @Test void nestedQualityUsesOriginalScreenUnits() {
        var small = PortalSampling.adaptive(.003);
        assertEquals(.75, small.density(), 1e-10);
        assertEquals(.5, small.ratio(), 1e-10);
        assertEquals(small, small.within(small));
        assertEquals(0, small.additionalBlur(small));
        assertEquals(.003, PortalSampling.stableCoverage(.0031, .003));
        assertEquals(.03, PortalSampling.stableCoverage(.03, .003));
        var limited = small.within(new PortalSampling(.25, 1, 30, 0));
        assertEquals(.25, limited.density());
        assertEquals(30, limited.maximumHz());
        assertEquals(.5, limited.ratio());
    }
}
