package art.arcane.portalforge.api;

import java.util.Objects;

/**
 * A placement that changes over game time. The server and every client evaluate the same motion from the
 * world's game time, so the server sends it once and the renderer interpolates between ticks.
 *
 * <p>{@code startTick} uses {@code level.getGameTime()}, which is shared by all dimensions. Before the start the
 * endpoint sits at {@code from}. A zero duration holds {@code to}.
 */
public record PortalMotion(PortalPlacement from, PortalPlacement to, long startTick, int durationTicks,
                           PortalEasing easing, PortalRepeat repeat) {
    /** The longest single run, in ticks: one in-game week. */
    public static final int MAX_DURATION = 24000 * 7;
    public static final PortalMotion REST = hold(PortalPlacement.IDENTITY);

    public PortalMotion {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(easing, "easing");
        Objects.requireNonNull(repeat, "repeat");
        if (durationTicks < 0 || durationTicks > MAX_DURATION) {
            throw new IllegalArgumentException("Portal motion must last between 0 and " + MAX_DURATION + " ticks.");
        }
        if (durationTicks == 0) {
            from = to;
            startTick = 0;
            easing = PortalEasing.LINEAR;
            repeat = PortalRepeat.ONCE;
        }
    }

    /** Holds one placement with no animation. */
    public static PortalMotion hold(PortalPlacement placement) {
        return new PortalMotion(placement, placement, 0, 0, PortalEasing.LINEAR, PortalRepeat.ONCE);
    }

    public boolean isRest() {
        return durationTicks == 0 && to.isIdentity();
    }

    /** True if the placement can still change at or after {@code tick}. */
    public boolean movingAt(double tick) {
        return durationTicks > 0 && (repeat != PortalRepeat.ONCE || tick < startTick + durationTicks);
    }

    /** The placement at a game time, which may include the partial tick. */
    public PortalPlacement at(double tick) {
        if (durationTicks == 0) return to;
        double progress = (tick - startTick) / durationTicks;
        if (progress <= 0) return from;
        progress = switch (repeat) {
            case ONCE -> Math.min(progress, 1);
            case LOOP -> progress - Math.floor(progress);
            case PING_PONG -> {
                double cycle = progress % 2;
                yield cycle <= 1 ? cycle : 2 - cycle;
            }
        };
        return from.lerp(to, easing.apply(progress));
    }
}
