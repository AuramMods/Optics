package art.arcane.portalforge;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PortalShadowRefreshTest {
    @Test void coalescesButCannotStarveTheLastRevision() {
        var refresh = new PortalShadowRefresh();
        assertTrue(refresh.due(0));
        for (int frame = 0; frame < 10; frame++) {
            refresh.changed(frame);
            assertFalse(refresh.due(frame));
        }
        assertTrue(refresh.due(10));
        refresh.submitted();
        assertTrue(refresh.due(11));
        refresh.changed(12);
        refresh.changed(15);
        assertFalse(refresh.due(18));
        assertTrue(refresh.due(19));
    }
}
