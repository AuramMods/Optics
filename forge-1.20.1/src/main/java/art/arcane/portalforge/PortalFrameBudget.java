package art.arcane.portalforge;

import java.util.function.LongSupplier;

final class PortalFrameBudget {
    enum Work { MESH, MATERIAL, PROPAGATE, MASK, CAPTURE, CROP, TRANSLUCENT, CHILD, VOXY, LIGHT, SHADOW, FIELDS, ACTOR }

    static final PortalFrameBudget FRAME = new PortalFrameBudget(System::nanoTime);
    static final int UPLOAD = 256 * 1024;
    private static final Work[] LANES = Work.values();
    private final LongSupplier clock;
    private long frameStart, started, spent, limit;
    private int frame, denied, next, reserved, bytes, materials, submissions;
    private boolean cold, active, initialized;

    PortalFrameBudget(LongSupplier clock) {
        this.clock = clock;
    }

    void begin(int number, int fps) {
        if (initialized && frame == number) return;
        long now = clock.getAsLong();
        long target = 1_000_000_000L / Math.max(1, fps >= 260 ? 60 : fps);
        long interval = now - frameStart;
        limit = !initialized || interval < target * 5 / 4 ? 1_000_000 : interval < target * 2 ? 500_000 : 200_000;
        frameStart = now;
        frame = number;
        initialized = true;
        cold = active = false;
        spent = bytes = submissions = materials = 0;
        reserved = 0;
        for (int offset = 0; denied != 0 && offset < LANES.length; offset++) {
            int lane = (next + offset) % LANES.length;
            if ((denied & (1 << lane)) == 0) continue;
            reserved = 1 << lane;
            next = (lane + 1) % LANES.length;
            break;
        }
        denied = 0;
    }

    boolean take(Work work, int upload) {
        int lane = 1 << work.ordinal();
        boolean expensive = work.ordinal() >= Work.MASK.ordinal();
        if (active || (reserved != 0 && reserved != lane) || spent >= limit || bytes + upload > UPLOAD
                || (expensive && cold) || (work == Work.MATERIAL && materials >= 2) || submissions >= 8) {
            denied |= lane;
            PortalLoadTrace.add(PortalLoadTrace.Field.deferred, 1);
            return false;
        }
        reserved = 0;
        denied &= ~lane;
        cold |= expensive;
        if (work == Work.MATERIAL) materials++;
        if (expensive || upload > 0 || work == Work.PROPAGATE) submissions++;
        bytes += upload;
        started = clock.getAsLong();
        active = true;
        return true;
    }

    void finish() {
        long duration = clock.getAsLong() - started;
        spent += duration;
        PortalLoadTrace.add(PortalLoadTrace.Field.prepNs, duration);
        active = false;
    }

    boolean run(Work work, Runnable task) {
        if (!take(work, 0)) return false;
        try {
            task.run();
            return true;
        } finally {
            finish();
        }
    }
}
