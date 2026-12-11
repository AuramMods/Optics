package art.arcane.portalforge;

import static org.lwjgl.opengl.GL41C.*;

/** A cropped render viewport expressed in original, jittered internal pixels. */
record PortalCrop(BlissPortalMask.Bounds bounds, int width, int height) {
    static PortalCrop of(BlissPortalMask.Bounds bounds, double density) {
        return new PortalCrop(bounds, Math.max(1, (int) Math.ceil(bounds.width() * density)),
            Math.max(1, (int) Math.ceil(bounds.height() * density)));
    }

    void viewport(int fullWidth, int fullHeight) {
        float rx = (float) width / bounds.width(), ry = (float) height / bounds.height();
        glViewportIndexedf(0, -bounds.x() * rx, -bounds.y() * ry, fullWidth * rx, fullHeight * ry);
        glScissor(0, 0, width, height);
    }

    void sourceCoordinates(int location) {
        glUniform4f(location, bounds.x(), bounds.y(), (float) bounds.width() / width, (float) bounds.height() / height);
    }
}
