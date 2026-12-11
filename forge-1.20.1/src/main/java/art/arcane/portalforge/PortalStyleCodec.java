package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalInstability;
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
        tag.putString("filter", style.filter().name());
        tag.putString("hold", style.hold().name());
        tag.putInt("tint", style.grade().rgb());
        tag.putFloat("desaturation", style.grade().desaturation());
        tag.putFloat("exposure", style.grade().exposure());
        return tag;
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
        return new PortalRenderStyle(sampling, Filter.valueOf(tag.getString("filter")), cadence,
            Hold.valueOf(tag.getString("hold")), new Grade(tag.getInt("tint"), tag.getFloat("desaturation"), tag.getFloat("exposure")));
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
