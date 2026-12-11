package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalInstability;
import art.arcane.portalforge.api.PortalOutline;
import art.arcane.portalforge.api.PortalQualityCurve;
import art.arcane.portalforge.api.PortalSurface;
import art.arcane.portalforge.api.PortalHistory;
import art.arcane.portalforge.api.PortalPackEffect;
import art.arcane.portalforge.api.PortalImageEffects;
import art.arcane.portalforge.api.PortalRenderStyle;
import art.arcane.portalforge.api.PortalRenderStyle.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

/** Shared versioned representation for save data, operator edits and the optional style channel. */
final class PortalStyleCodec {
    private PortalStyleCodec() {}

    static CompoundTag write(PortalRenderStyle style) {
        var tag = new CompoundTag();
        tag.putInt("version", 1);
        if (style.sampling() instanceof Density density) tag.putFloat("density", density.scale());
        if (style.sampling() instanceof Grid grid) {
            tag.putInt("columns", grid.columns());
            tag.putInt("rows", grid.rows());
        }
        if (style.cadence() instanceof MaxFps fps) tag.putFloat("fps", fps.hz());
        else if (style.cadence() instanceof FrameRatio ratio) tag.putFloat("ratio", ratio.ratio());
        else if (style.cadence() == Rate.EVERY_FRAME) tag.putBoolean("everyFrame", true);
        // Older style readers require one of their original enum values.
        if (style.filter() == Filter.GAUSSIAN) tag.putBoolean("gaussian", true);
        tag.putString("filter", style.filter() == Filter.GAUSSIAN ? Filter.FILTERED.name() : style.filter().name());
        tag.putString("hold", style.hold().name());
        tag.putInt("tint", style.grade().rgb());
        tag.putFloat("desaturation", style.grade().desaturation());
        tag.putFloat("exposure", style.grade().exposure());
        if (style.outline().classification() == PortalOutline.Classification.TILES) tag.putBoolean("coverageTiles", true);
        style.outline().steps().ifPresent(grid -> {
            tag.putInt("stepColumns", grid.columns());
            tag.putInt("stepRows", grid.rows());
        });
        if (style.outline().mask() instanceof PortalOutline.Bits bits) {
            tag.putInt("maskWidth", bits.width());
            tag.putInt("maskHeight", bits.height());
            tag.putString("maskBits", bits.hex());
        } else if (style.outline().mask() instanceof PortalOutline.Texture texture) tag.putString("maskTexture", texture.id().toString());
        else if (style.outline().mask() instanceof PortalOutline.SpriteMasks sprites) tag.putString("maskSprites", sprites.directory().toString());
        if (!style.qualityCurve().equals(PortalQualityCurve.DEFAULT)) {
            var curve = new CompoundTag();
            curve.put("small", point(style.qualityCurve().small()));
            curve.put("medium", point(style.qualityCurve().medium()));
            curve.put("large", point(style.qualityCurve().large()));
            var grazing = style.qualityCurve().grazing();
            if (!grazing.equals(PortalQualityCurve.Grazing.NEUTRAL)) {
                curve.putFloat("angleStart",grazing.start()); curve.putFloat("angleEnd",grazing.end());
                curve.putFloat("angleDensity",grazing.density()); curve.putFloat("angleCadence",grazing.cadence());
            }
            tag.put("curve", curve);
        }
        var fx = style.imageEffects();
        if (!fx.equals(PortalImageEffects.CLEAR)) {
            var effects = new CompoundTag();
            effects.putFloat("blur", fx.blur());
            effects.putFloat("grazingStart", fx.grazingStart());
            effects.putFloat("grazingEnd", fx.grazingEnd());
            effects.putFloat("grazingBlur", fx.grazingBlur());
            effects.putInt("hazeRgb", fx.hazeRgb());
            effects.putFloat("haze", fx.haze());
            effects.putFloat("warp", fx.warp());
            effects.putFloat("instabilityWarp", fx.instabilityWarp());
            effects.putFloat("warpHz", fx.warpHz());
            tag.put("imageEffects", effects);
        }
        var surface = style.surface();
        if (!surface.equals(PortalSurface.CLEAR)) {
            var coating = new CompoundTag();
            coating.putFloat("strength", surface.strength());
            coating.putFloat("roughness", surface.roughness());
            coating.putFloat("fresnel", surface.fresnel());
            coating.putInt("fallback", surface.fallbackRgb());
            coating.putString("blend", surface.blend().name());
            tag.put("surface", coating);
        }
        var history = style.history();
        if (!history.automatic()) {
            var h = new CompoundTag();
            h.putFloat("fade", history.fadeSeconds());
            h.putFloat("halfLife", history.trailHalfLife());
            h.putFloat("shutter", history.shutter());
            tag.put("history", h);
        }
        var effect = style.packEffect();
        if (!effect.equals(PortalPackEffect.NONE)) {
            var values = new CompoundTag();
            values.putString("id", effect.id().toString());
            values.putFloat("x", effect.x());
            values.putFloat("y", effect.y());
            values.putFloat("z", effect.z());
            values.putFloat("w", effect.w());
            tag.put("packEffect", values);
        }
        return tag;
    }

    private static CompoundTag point(PortalQualityCurve.Point value) {
        var tag = new CompoundTag();
        tag.putFloat("coverage", value.coverage());
        tag.putFloat("density", value.density());
        tag.putFloat("ratio", value.ratio());
        tag.putFloat("blur", value.blur());
        return tag;
    }

    private static PortalQualityCurve.Point point(CompoundTag tag) {
        return new PortalQualityCurve.Point(tag.getFloat("coverage"), tag.getFloat("density"), tag.getFloat("ratio"), tag.getFloat("blur"));
    }

    static PortalRenderStyle read(CompoundTag tag) {
        if (tag.getInt("version") != 1) throw new IllegalArgumentException("Unknown portal style version.");
        Sampling sampling = Automatic.COVERAGE;
        if (tag.contains("density")) sampling = new Density(tag.getFloat("density"));
        else if (tag.contains("columns")) sampling = new Grid(tag.getInt("columns"), tag.getInt("rows"));
        Cadence cadence = Rate.COVERAGE;
        if (tag.contains("fps")) cadence = new MaxFps(tag.getFloat("fps"));
        else if (tag.contains("ratio")) cadence = new FrameRatio(tag.getFloat("ratio"));
        else if (tag.getBoolean("everyFrame")) cadence = Rate.EVERY_FRAME;
        var outline = PortalOutline.SMOOTH;
        if (tag.getBoolean("coverageTiles")) outline = outline.withClassification(PortalOutline.Classification.TILES);
        if (tag.contains("stepColumns")) outline = outline.withSteps(tag.getInt("stepColumns"), tag.getInt("stepRows"));
        if (tag.contains("maskBits")) outline = outline.withMask(new PortalOutline.Bits(
            tag.getInt("maskWidth"), tag.getInt("maskHeight"), tag.getString("maskBits")));
        else if (tag.contains("maskTexture")) outline = outline.withMask(new PortalOutline.Texture(new ResourceLocation(tag.getString("maskTexture"))));
        else if (tag.contains("maskSprites")) outline = outline.withMask(new PortalOutline.SpriteMasks(new ResourceLocation(tag.getString("maskSprites"))));
        var curve = PortalQualityCurve.DEFAULT;
        if (tag.contains("curve")) {
            var c = tag.getCompound("curve");
            curve = new PortalQualityCurve(point(c.getCompound("small")), point(c.getCompound("medium")), point(c.getCompound("large")));
            if (c.contains("angleDensity")) curve = curve.withGrazing(new PortalQualityCurve.Grazing(
                c.getFloat("angleStart"),c.getFloat("angleEnd"),c.getFloat("angleDensity"),c.getFloat("angleCadence")));
        }
        var effects = PortalImageEffects.CLEAR;
        if (tag.contains("imageEffects")) {
            var e = tag.getCompound("imageEffects");
            effects = new PortalImageEffects(e.getFloat("blur"), e.getFloat("grazingStart"), e.getFloat("grazingEnd"),
                e.getFloat("grazingBlur"), e.getInt("hazeRgb"), e.getFloat("haze"), e.getFloat("warp"), e.getFloat("instabilityWarp"), e.getFloat("warpHz"));
        }
        var surface = PortalSurface.CLEAR;
        if (tag.contains("surface")) {
            var c = tag.getCompound("surface");
            surface = new PortalSurface(c.getFloat("strength"), c.getFloat("roughness"), c.getFloat("fresnel"),
                c.getInt("fallback"), PortalSurface.Blend.valueOf(c.getString("blend")));
        }
        var h = tag.getCompound("history");
        var history = !tag.contains("history") ? PortalHistory.AUTO : new PortalHistory(h.getFloat("fade"), h.getFloat("halfLife"), h.getFloat("shutter"));
        var effect = PortalPackEffect.NONE;
        if (tag.contains("packEffect")) {
            var e = tag.getCompound("packEffect");
            effect = new PortalPackEffect(new ResourceLocation(e.getString("id")),
                e.getFloat("x"), e.getFloat("y"), e.getFloat("z"), e.getFloat("w"));
        }
        return new PortalRenderStyle(sampling, tag.getBoolean("gaussian") ? Filter.GAUSSIAN : Filter.valueOf(tag.getString("filter")), cadence,
            Hold.valueOf(tag.getString("hold")), new Grade(tag.getInt("tint"), tag.getFloat("desaturation"), tag.getFloat("exposure")), outline, curve, effects, surface, history, effect);
    }

    static CompoundTag writeSignal(PortalInstability signal) {
        var tag = new CompoundTag();
        tag.putString("mod", signal.controller().toString());
        tag.putFloat("from", signal.from());
        tag.putFloat("to", signal.to());
        tag.putLong("start", signal.startTick());
        tag.putInt("duration", signal.durationTicks());
        return tag;
    }

    static PortalInstability readSignal(CompoundTag tag) {
        return new PortalInstability(java.util.Objects.requireNonNull(ResourceLocation.tryParse(tag.getString("mod"))), tag.getFloat("from"),
            tag.getFloat("to"), tag.getLong("start"), tag.getInt("duration"));
    }
}
