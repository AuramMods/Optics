package art.arcane.portalforge;

final class PortalShadowRefresh {
    private long since = -1, latest;

    void changed(long frame) {
        if (since < 0) since = frame;
        latest = frame;
    }

    boolean due(long frame) {
        return since < 0 || frame - latest >= 4 || frame - since >= 10;
    }

    void submitted() { since = -1; }
}
