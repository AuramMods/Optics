package art.arcane.portalforge;

import art.arcane.optics.stream.Brick;
import art.arcane.optics.stream.ViewStreamLimits;
import java.nio.ShortBuffer;
import java.util.function.IntUnaryOperator;

final class PortalMaterialQueue {
    static final int SIZE = 27;
    private final Brick[] uploaded = new Brick[SIZE];
    private final Brick[] desired = new Brick[SIZE];
    private int pending, cursor = SIZE / 2;

    void set(int index, Brick brick) {
        desired[index] = brick;
        var current = uploaded[index];
        if (current == brick || (current != null && brick != null && current.sameCells(brick))) {
            pending &= ~(1 << index);
            uploaded[index] = brick;
        } else pending |= 1 << index;
    }

    int next() {
        if (pending == 0) return -1;
        int tail = pending >>> cursor;
        return tail == 0 ? Integer.numberOfTrailingZeros(pending) : cursor + Integer.numberOfTrailingZeros(tail);
    }

    Brick brick(int index) { return desired[index]; }

    void complete(int index) {
        uploaded[index] = desired[index];
        pending &= ~(1 << index);
        cursor = (index + 1) % SIZE;
    }

    static void convert(Brick brick, IntUnaryOperator lookup, short[] palette, ShortBuffer cells) {
        for (int index = 0; index < brick.localPalette().length; index++) {
            palette[index] = (short) lookup.applyAsInt(brick.localPalette()[index]);
        }
        for (int cell = 0; cell < ViewStreamLimits.BRICK_CELLS; cell++) {
            int source = ViewStreamLimits.brickCellIndex(cell & 15, cell >> 4 & 15, cell >> 8);
            cells.put(palette[brick.localIndexAt(source)]);
        }
        cells.flip();
    }
}
