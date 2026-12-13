package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalRenderStyle;
import art.arcane.portalforge.api.PortalImageEffects;
import art.arcane.portalforge.api.PortalSurface;
import art.arcane.portalforge.api.PortalVolume;
import art.arcane.portalforge.api.PortalHistory;
import art.arcane.portalforge.api.PortalPackEffect;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import java.nio.FloatBuffer;

/** Describes the same sample lattice to Bliss lighting and reconstruction. Coordinates use the internal viewport. */
record PortalProjectionSamples(Matrix3f fromUv, Matrix3f toUv, int gridX, int gridY, float density,
                               float blur, int gridOwner, double gridDensity, PortalRenderStyle.Filter filter, boolean stableGrid, BlissPortalMask.Bounds crop, PortalImageEffects effects,
                               PortalSurface surface, PortalHistory history, PortalFrameCache.Previous previous,
                               PortalPackEffect packEffect, float displayTime, float captureTime,
                               Matrix4f volumeToPixel, Matrix4f recordedVolume, PortalVolume volume, boolean lockVolume) {
    static final int COLUMNS = 38;
    private static final boolean REFERENCE = Boolean.getBoolean("optics.portal.directReference");

    static PortalProjectionSamples of(BlissPortalMask.View view, PortalRenderStyle style, PortalFrameCache.Binding capture, float displayTime, PortalProjectionSamples parent) {
        var matrix = view.uvToPixel();
        var inverse = matrix != null && Math.abs(matrix.determinant()) > 1e-6f ? matrix.invert(new Matrix3f()) : null;
        var grid = style.sampling() instanceof PortalRenderStyle.Grid size && (inverse != null || view.volumeToPixel() != null) ? size : null;
        double gridDensity = grid != null && matrix != null ? BlissPortalMask.gridDensity(grid, matrix, true) : 1;
        boolean inheritGrid = parent != null && parent.gridOwner() > 0 && (grid == null || parent.gridDensity() <= gridDensity);
        int gridOwner = inheritGrid ? parent.gridOwner() : grid == null ? 0 : view.id();
        var effects = style.imageEffects();
        double grazing = 0;
        if (effects.grazingBlur() > 0 && (view.root().volume() == null || view.root().workshop() != null)) {
            double degrees = view.incidenceDegrees();
            double t = Math.clamp((degrees - effects.grazingStart()) / (effects.grazingEnd() - effects.grazingStart()), 0, 1);
            grazing = effects.grazingBlur() * t * t * (3 - 2 * t);
        }
        float blurRadius = (float) Math.min(8, Math.hypot(view.quality().blur(), Math.hypot(effects.blur(), grazing)));
        return new PortalProjectionSamples(matrix, inverse,
            inheritGrid ? parent.gridX() : grid == null ? 0 : grid.columns(),
            inheritGrid ? parent.gridY() : grid == null ? 0 : grid.rows(),
            REFERENCE ? 1 : (float) view.quality().density(), REFERENCE ? 0 : blurRadius,
            gridOwner, inheritGrid ? parent.gridDensity() : gridDensity,
            inheritGrid ? parent.filter() : style.filter(), grid != null && view.quality().density() < 1 && !REFERENCE, view.bounds(), effects, style.surface(),
            style.history().resolved(style, view.quality().ratio() < 1 || Double.isFinite(view.quality().maximumHz())), capture == null ? null : capture.previous(),
            style.packEffect(), displayTime, capture == null ? displayTime : displayTime - capture.age(), view.volumeToPixel(),
            capture == null ? null : capture.recordedVolume(), view.root().volume() == null ? null : view.root().volume().volume(),
            capture != null && view.root().cameraBlock() == null && style.hold() == PortalRenderStyle.Hold.SURFACE_LOCKED);
    }

    void write(FloatBuffer out) {
        matrix(out, fromUv);
        matrix(out, toUv);
        out.put(gridX).put(gridY).put(density).put(blur);
        out.put(crop.x()).put(crop.y()).put(crop.width()).put(crop.height());
        out.put(filter == PortalRenderStyle.Filter.NEAREST ? 1 : 0).put(gridOwner).put(filter == PortalRenderStyle.Filter.GAUSSIAN ? 1 : 0).put(stableGrid ? 1 : 0);
        int rgb = effects.hazeRgb();
        out.put(BlissPortalLighting.linear(rgb >> 16)).put(BlissPortalLighting.linear(rgb >> 8))
            .put(BlissPortalLighting.linear(rgb)).put(effects.haze());
        out.put(effects.warp()).put(effects.instabilityWarp()).put(effects.warpHz()).put(0);
        out.put(surface.strength()).put(surface.roughness()).put(surface.fresnel()).put(surface.blend().ordinal());
        int fallback = surface.fallbackRgb();
        out.put(BlissPortalLighting.linear(fallback >> 16)).put(BlissPortalLighting.linear(fallback >> 8))
            .put(BlissPortalLighting.linear(fallback)).put(0);
        out.put(history.fadeSeconds()).put(history.trailHalfLife()).put(history.shutter()).put(previous == null ? 0 : previous.interval());
        if (previous == null) out.put(0).put(0).put(0).put(0);
        else {
            var bounds = previous.bounds();
            out.put(bounds.x()).put(bounds.y()).put(bounds.width()).put(bounds.height());
        }
        matrix(out, previous == null ? null : previous.currentToPrevious());
        matrix(out, previous == null ? null : previous.motion().direction());
        if (previous == null) out.put(0).put(0).put(0).put(0);
        else {
            var offset = previous.motion().offset();
            out.put(offset.x).put(offset.y).put(offset.z).put(0);
        }
        long key = packEffect.shaderKey();
        for (int shift = 0; shift < 64; shift += 16) out.put((key >>> shift) & 0xffff);
        out.put(packEffect.x()).put(packEffect.y()).put(packEffect.z()).put(packEffect.w());
        out.put(displayTime).put(captureTime).put(0).put(0);
        matrix(out, volumeToPixel);
        matrix(out, volumeToPixel == null ? null : volumeToPixel.invert(new Matrix4f()));
        matrix(out, recordedVolume);
        if (volume == null) out.put(0).put(0).put(0).put(0);
        else out.put(volume.sizeX()).put(volume.sizeY()).put(volume.sizeZ()).put(lockVolume ? 1 : 0);
    }

    private static void matrix(FloatBuffer out, Matrix4f m) {
        if (m == null) {
            for (int i = 0; i < 16; i++) out.put(0);
        } else {
            m.get(out);
            out.position(out.position() + 16);
        }
    }

    private static void matrix(FloatBuffer out, Matrix3f m) {
        if (m == null) {
            for (int i = 0; i < 12; i++) out.put(0);
            return;
        }
        out.put(m.m00()).put(m.m01()).put(m.m02()).put(0);
        out.put(m.m10()).put(m.m11()).put(m.m12()).put(0);
        out.put(m.m20()).put(m.m21()).put(m.m22()).put(0);
    }
}
