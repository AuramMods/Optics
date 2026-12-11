package art.arcane.optics.aperture;

import art.arcane.optics.aperture.AperturePolygon.ClipVertex;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ProjectedApertureTest {
    private static ClipVertex[] wall(double side, double distance) {
        var corners = new ClipVertex[4];
        for (int i = 0; i < 4; i++) corners[i] = new ClipVertex(((i & 1) - 0.5) * side,
            ((i >> 1) - 0.5) * side, distance - 2, distance);
        return corners;
    }

    @Test void equalAngularSizeAndNestedClipping() {
        var viewport = ProjectedAperture.VIEWPORT;
        var near = viewport.opening(wall(1, 10));
        var far = viewport.opening(wall(2, 20));
        assertEquals(near.coverage(), far.coverage(), 1e-12);
        assertEquals(0.0025, near.coverage(), 1e-12);
        assertEquals(near.coverage(), near.opening(wall(4, 10)).coverage(), 1e-12);
        assertEquals(near.coverage(), near.opening(wall(1, 10)).coverage(), 1e-12);
    }

    @Test void nearPlaneAndViewportClipBeforeComputingArea() {
        assertEquals(0, ProjectedAperture.VIEWPORT.opening(wall(4, 0.5)).coverage());
        var box = new ClipVertex[8];
        System.arraycopy(wall(4, 0.5), 0, box, 0, 4);
        System.arraycopy(wall(4, 4), 0, box, 4, 4);
        assertEquals(1, ProjectedAperture.VIEWPORT.opening(box).coverage(), 1e-12);
    }

    @Test void obliqueAncestorClipsThePolygonInsteadOfItsBounds() {
        var diamond = new ClipVertex[]{new ClipVertex(-1, 0, 0, 1), new ClipVertex(0, -1, 0, 1),
            new ClipVertex(0, 1, 0, 1), new ClipVertex(1, 0, 0, 1)};
        var root = ProjectedAperture.VIEWPORT.opening(diamond);
        assertEquals(0.5, root.coverage(), 1e-12);
        var corner = wall(.125, 1);
        for (int i = 0; i < 4; i++) corner[i] = new ClipVertex(corner[i].x() + 0.9, corner[i].y() + 0.9, 0, 1);
        assertEquals(0, root.opening(corner).coverage());
    }
}
