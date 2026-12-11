package art.arcane.portalforge;

import net.minecraft.client.Minecraft;

import java.util.ArrayList;

/** Holds early local particle batches until the current frame has resolved its portal depth. */
public final class BlissPortalParticles {
    private static final ArrayList<Runnable> pending = new ArrayList<>(3);
    private static boolean beforeMask;

    private BlissPortalParticles() {}

    public static void beginFrame(boolean bliss) {
        pending.clear();
        var level = Minecraft.getInstance().level;
        beforeMask = bliss && level != null && !ClientPortalViews.roots(level.dimension().location()).isEmpty();
    }

    public static boolean beforeMask() {
        return beforeMask;
    }

    public static void defer(Runnable draw) {
        pending.add(draw);
    }

    public static void drawPending() {
        beforeMask = false;
        try {
            for (int i = 0; i < pending.size(); i++) pending.get(i).run();
        } finally {
            pending.clear();
        }
    }
}
