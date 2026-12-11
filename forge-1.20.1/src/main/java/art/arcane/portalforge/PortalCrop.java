package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalRenderStyle;

import static org.lwjgl.opengl.GL41C.*;

/** A cropped render viewport expressed in original, jittered internal pixels. */
record PortalCrop(BlissPortalMask.Bounds bounds, int width, int height, boolean stable) {
    static PortalCrop of(BlissPortalMask.Bounds bounds, double density) {
        return new PortalCrop(bounds, Math.max(1, (int) Math.ceil(bounds.width() * density)),
            Math.max(1, (int) Math.ceil(bounds.height() * density)), false);
    }

    static PortalCrop forView(BlissPortalMask.View view, double density, int screenWidth, int screenHeight) {
        var bounds = view.bounds();
        var id = view.root().source().id();
        var style = PortalStyleScreen.preview(id, ClientPortalViews.style(id));
        if (density >= 1 || !(style.sampling() instanceof PortalRenderStyle.Grid))
            return of(bounds, density);
        // The capture cells keep a fixed pitch and origin as TAA moves the mask's integer bounding box.
        int step = Math.max(1, (int) Math.round(1 / density));
        int left = bounds.x() / step * step, bottom = bounds.y() / step * step;
        int right = Math.min(screenWidth, ((bounds.x() + bounds.width() + step - 1) / step) * step);
        int top = Math.min(screenHeight, ((bounds.y() + bounds.height() + step - 1) / step) * step);
        var region = new BlissPortalMask.Bounds(left, bottom, right - left, top - bottom);
        return new PortalCrop(region, (region.width() + step - 1) / step, (region.height() + step - 1) / step, true);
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
