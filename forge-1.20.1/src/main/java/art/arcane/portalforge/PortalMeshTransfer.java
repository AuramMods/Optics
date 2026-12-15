package art.arcane.portalforge;

import java.nio.ByteBuffer;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntFunction;

final class PortalMeshTransfer<Mesh> {
    private Mesh staged;
    private boolean complete;

    boolean advance(PortalFrameBudget budget, ByteBuffer source, IntFunction<Mesh> allocate,
                    BiConsumer<Mesh, ByteBuffer> copy) {
        while (source.hasRemaining()) {
            int length = Math.min(PortalFrameBudget.UPLOAD, source.remaining());
            if (!budget.take(PortalFrameBudget.Work.MESH, length)) return false;
            try {
                if (staged == null) staged = allocate.apply(source.remaining());
                int limit = source.limit();
                try {
                    source.limit(source.position() + length);
                    copy.accept(staged, source);
                } finally {
                    source.limit(limit);
                }
            } finally {
                budget.finish();
            }
        }
        complete = true;
        return true;
    }

    Mesh publish() {
        if (!complete) throw new IllegalStateException("Incomplete portal mesh");
        Mesh result = staged;
        staged = null;
        complete = false;
        return result;
    }

    long bytes(java.util.function.ToLongFunction<Mesh> size) {
        return staged == null ? 0 : size.applyAsLong(staged);
    }

    void discard(Consumer<Mesh> release) {
        if (staged != null) release.accept(staged);
        staged = null;
        complete = false;
    }
}
