package art.arcane.portalforge;

import java.nio.ByteBuffer;

/** Fits Create's wheel, pin and piston transforms once per resident style. */
final class PortalBogeyMotion {
    static final int STRIDE = PortalTerrainMesh.STRIDE + 14 * Float.BYTES;
    // Create's standard large bogey renderer advances its belt in atlas space.
    private static final double BELT_CYCLES_PER_DEGREE = 0.0054541538F;

    private PortalBogeyMotion() {}

    static float beltPhase(double degrees) {
        double turns = degrees * BELT_CYCLES_PER_DEGREE;
        return (float) (turns - Math.floor(turns));
    }

    static PortalTerrainMesh.BuiltBogey fit(ByteBuffer rest, ByteBuffer quarter, ByteBuffer half,
                                           ByteBuffer diagonal, ByteBuffer oppositeDiagonal) {
        int bytes = rest.limit();
        int size = PortalTerrainMesh.STRIDE;
        if (bytes != quarter.limit() || bytes != half.limit() || bytes != diagonal.limit()
            || bytes != oppositeDiagonal.limit()) return null;

        var data = ByteBuffer.allocate(bytes / size * STRIDE).order(rest.order());
        float radiusSquared = 0;
        for (int offset = 0; offset < bytes; offset += size) {
            data.put(rest.slice(offset, size));
            float vertexRadius = fitVector(data, rest, quarter, half, diagonal, oppositeDiagonal, offset, false);
            float normals = fitVector(data, rest, quarter, half, diagonal, oppositeDiagonal, offset, true);
            if (vertexRadius < 0 || normals < 0) return null;
            radiusSquared = Math.max(radiusSquared, vertexRadius);
            for (int axis = 0; axis < 2; axis++) {
                int index = offset + 16 + axis * Float.BYTES;
                float base = rest.getFloat(index);
                float scroll = (quarter.getFloat(index) - base) / beltPhase(90);
                if (!matchesUv(half, index, base, scroll, 180)
                    || !matchesUv(diagonal, index, base, scroll, 45)
                    || !matchesUv(oppositeDiagonal, index, base, scroll, 225)) return null;
                data.putFloat(scroll);
            }
        }
        return new PortalTerrainMesh.BuiltBogey(data.flip(), (float) Math.sqrt(radiusSquared), true);
    }

    private static float fitVector(ByteBuffer target, ByteBuffer rest, ByteBuffer quarter, ByteBuffer half,
                                   ByteBuffer diagonal, ByteBuffer oppositeDiagonal, int vertex, boolean normal) {
        float radiusSquared = 0;
        int offset = target.position();
        float diagonalFactor = (float) Math.sqrt(0.5);
        float tolerance = normal ? 0.025F : 0.001F;
        for (int axis = 0; axis < 3; axis++) {
            int index = normal ? vertex + 28 + axis : vertex + axis * Float.BYTES;
            float base = component(rest, index, normal);
            float cosine = (base - component(half, index, normal)) * 0.5F;
            float center = base - cosine;
            float sine = component(quarter, index, normal) - center;
            float projected = diagonalFactor * (cosine + sine);
            if (!(Math.abs(center + projected - component(diagonal, index, normal)) <= tolerance
                && Math.abs(center - projected - component(oppositeDiagonal, index, normal)) <= tolerance)) return -1;
            target.putFloat(offset + axis * Float.BYTES, sine);
            target.putFloat(offset + (axis + 3) * Float.BYTES, cosine);
            float bound = Math.abs(center) + (float) Math.hypot(sine, cosine);
            radiusSquared += bound * bound;
        }
        target.position(offset + 6 * Float.BYTES);
        return radiusSquared;
    }

    private static float component(ByteBuffer vertices, int index, boolean normal) {
        return normal ? vertices.get(index) / 127.0F : vertices.getFloat(index);
    }

    private static boolean matchesUv(ByteBuffer sample, int index, float base, float scroll, double angle) {
        return Math.abs(base + scroll * beltPhase(angle) - sample.getFloat(index)) <= 0.00001F;
    }
}
