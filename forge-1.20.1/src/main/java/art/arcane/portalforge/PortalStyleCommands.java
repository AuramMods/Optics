package art.arcane.portalforge;

import art.arcane.portalforge.api.OpticsPortalsApi;
import art.arcane.portalforge.api.PortalRenderStyle;
import art.arcane.portalforge.api.PortalRenderStyle.*;
import art.arcane.portalforge.api.PortalService;
import art.arcane.portalforge.api.PortalOutline;
import art.arcane.portalforge.api.PortalQualityCurve;
import art.arcane.portalforge.api.PortalSurface;
import art.arcane.portalforge.api.PortalHistory;
import art.arcane.portalforge.api.PortalPackEffect;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import art.arcane.portalforge.api.PortalStyleState;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.Component;
import java.util.UUID;
import java.util.function.Function;
import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

final class PortalStyleCommands {
    private PortalStyleCommands() {}

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return literal("style").requires(source -> source.hasPermission(2))
            .then(literal("edit")
                .then(literal("nearest").executes(c -> open(c, ctx -> nearest(ctx.getSource()))))
                .then(literal("defaults").executes(c -> open(c, ctx -> null)))
                .then(argument("id", UuidArgument.uuid()).executes(c -> open(c, ctx -> UuidArgument.getUuid(ctx, "id")))))
            .then(fields(literal("defaults"), c -> null))
            .then(fields(literal("nearest"), c -> nearest(c.getSource())))
            .then(fields(argument("id", UuidArgument.uuid()), c -> UuidArgument.getUuid(c, "id")));
    }

    private static int open(CommandContext<CommandSourceStack> c, Function<CommandContext<CommandSourceStack>, UUID> target)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var player = c.getSource().getPlayerOrException();
        try {
            PortalStyleEditorPackets.open(player, target.apply(c));
            return 1;
        } catch (IllegalArgumentException e) {
            c.getSource().sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    private static ArgumentBuilder<CommandSourceStack, ?> fields(ArgumentBuilder<CommandSourceStack, ?> root,
            Function<CommandContext<CommandSourceStack>, UUID> target) {
        root.executes(c -> edit(c, target, null));
        root.then(literal("reset").executes(c -> edit(c, target, (ctx, style) -> null)));
        var preset = literal("preset");
        preset.then(literal("adaptive").executes(c -> edit(c, target, (ctx, s) -> PortalRenderStyle.ADAPTIVE)));
        preset.then(literal("clear").executes(c -> edit(c, target, (ctx, s) -> PortalRenderStyle.CLEAR)));
        preset.then(literal("pixel_mirror").executes(c -> edit(c, target, (ctx, s) -> PortalRenderStyle.pixelGrid(48, 64))));
        preset.then(literal("frosted").executes(c -> edit(c, target, (ctx, s) -> PortalRenderStyle.FROSTED)));
        root.then(preset);
        root.then(literal("grid").then(argument("columns", IntegerArgumentType.integer(1, 4096))
            .then(argument("rows", IntegerArgumentType.integer(1, 4096)).executes(c -> edit(c, target, (ctx, style) ->
                style.withSampling(new Grid(IntegerArgumentType.getInteger(ctx, "columns"), IntegerArgumentType.getInteger(ctx, "rows"))))))));
        root.then(literal("sampling").then(literal("auto").executes(c -> edit(c, target, (ctx, s) -> s.withSampling(Automatic.COVERAGE)))));
        var classification = literal("classification");
        for (var mode : PortalOutline.Classification.values())
            classification.then(literal(mode.name().toLowerCase(java.util.Locale.ROOT)).executes(c -> edit(c, target,
                (ctx, s) -> s.withOutline(s.outline().withClassification(mode)))));
        root.then(classification);
        root.then(literal("outline")
            .then(literal("smooth").executes(c -> edit(c, target, (ctx, s) -> s.withOutline(s.outline().smoothEdges()))))
            .then(literal("steps").then(argument("columns", IntegerArgumentType.integer(1, 4096))
                .then(argument("rows", IntegerArgumentType.integer(1, 4096)).executes(c -> edit(c, target, (ctx, s) ->
                    s.withOutline(s.outline().withSteps(IntegerArgumentType.getInteger(ctx, "columns"), IntegerArgumentType.getInteger(ctx, "rows")))))))));
        root.then(literal("mask")
            .then(literal("none").executes(c -> edit(c, target, (ctx, s) -> s.withOutline(s.outline().withMask(PortalOutline.Full.INSTANCE)))))
            .then(literal("texture").then(argument("asset", ResourceLocationArgument.id()).executes(c -> edit(c, target, (ctx, s) ->
                s.withOutline(s.outline().withMask(new PortalOutline.Texture(ResourceLocationArgument.getId(ctx, "asset"))))))))
            .then(literal("sprites").then(argument("directory", ResourceLocationArgument.id()).executes(c -> edit(c, target, (ctx, s) ->
                s.withOutline(s.outline().withMask(new PortalOutline.SpriteMasks(ResourceLocationArgument.getId(ctx, "directory"))))))))
            .then(literal("bits").then(argument("width", IntegerArgumentType.integer(1, 128))
                .then(argument("height", IntegerArgumentType.integer(1, 128)).then(argument("hex", StringArgumentType.word())
                    .executes(c -> edit(c, target, (ctx, s) -> s.withOutline(s.outline().withMask(new PortalOutline.Bits(
                        IntegerArgumentType.getInteger(ctx, "width"), IntegerArgumentType.getInteger(ctx, "height"),
                        StringArgumentType.getString(ctx, "hex")))))))))));
        root.then(number("density", 0, 1, target, (s, x) -> s.withSampling(new Density(x))));
        root.then(number("fps", 0, 1000, target, (s, x) -> s.withCadence(new MaxFps(x))));
        root.then(number("ratio", 0, 1, target, (s, x) -> s.withCadence(new FrameRatio(x))));
        root.then(literal("cadence").then(literal("auto").executes(c -> edit(c, target, (ctx, s) -> s.withCadence(Rate.COVERAGE))))
            .then(literal("every_frame").executes(c -> edit(c, target, (ctx, s) -> s.withCadence(Rate.EVERY_FRAME)))));
        var hold = literal("hold");
        for (var value : Hold.values()) hold.then(literal(value.name().toLowerCase(java.util.Locale.ROOT))
            .executes(c -> edit(c, target, (ctx, s) -> s.withHold(value))));
        root.then(hold);
        var filter = literal("filter");
        for (var value : Filter.values()) filter.then(literal(value.name().toLowerCase(java.util.Locale.ROOT))
            .executes(c -> edit(c, target, (ctx, s) -> s.withFilter(value))));
        root.then(filter);
        root.then(literal("tint").then(argument("rgb", StringArgumentType.word()).executes(c -> edit(c, target,
            (ctx, s) -> {
                String rgb = StringArgumentType.getString(ctx, "rgb");
                return s.withGrade(new Grade(rgb(rgb), s.grade().desaturation(), s.grade().exposure()));
            }))));
        root.then(number("desaturation", 0, 1, target, (s, x) -> s.withGrade(new Grade(s.grade().rgb(), x, s.grade().exposure()))));
        root.then(number("exposure", -12, 12, target, (s, x) -> s.withGrade(new Grade(s.grade().rgb(), s.grade().desaturation(), x))));
        root.then(number("blur", 0, 8, target, (s, x) -> s.withImageEffects(s.imageEffects().withBlur(x))));
        root.then(literal("grazing").then(argument("start", FloatArgumentType.floatArg(0, 90))
            .then(argument("end", FloatArgumentType.floatArg(0, 90)).then(argument("pixels", FloatArgumentType.floatArg(0, 8))
            .executes(c -> edit(c, target, (ctx, s) -> s.withImageEffects(s.imageEffects().withGrazing(
                value(ctx, "start"), value(ctx, "end"), value(ctx, "pixels")))))))));
        root.then(literal("haze").then(argument("rgb", StringArgumentType.word()).then(argument("strength", FloatArgumentType.floatArg(0, 1))
            .executes(c -> edit(c, target, (ctx, s) -> s.withImageEffects(s.imageEffects().withHaze(
                rgb(StringArgumentType.getString(ctx, "rgb")), value(ctx, "strength"))))))));
        root.then(literal("warp").then(argument("pixels", FloatArgumentType.floatArg(0, 32))
            .then(argument("instabilityPixels", FloatArgumentType.floatArg(0, 32)).then(argument("hz", FloatArgumentType.floatArg(0, 20))
            .executes(c -> edit(c, target, (ctx, s) -> s.withImageEffects(s.imageEffects().withWarp(
                value(ctx, "pixels"), value(ctx, "instabilityPixels"), value(ctx, "hz")))))))));
        var blend = argument("fallback", StringArgumentType.word());
        for (var mode : PortalSurface.Blend.values()) {
            blend.then(literal(mode.name().toLowerCase(java.util.Locale.ROOT)).executes(c -> edit(c, target,
                (ctx, s) -> s.withSurface(new PortalSurface(value(ctx, "strength"), value(ctx, "roughness"),
                    value(ctx, "fresnel"), rgb(StringArgumentType.getString(ctx, "fallback")), mode)))));
        }
        root.then(literal("coating").then(literal("off").executes(c -> edit(c, target, (ctx, s) -> s.withSurface(PortalSurface.CLEAR))))
            .then(argument("strength", FloatArgumentType.floatArg(0, 1)).then(argument("roughness", FloatArgumentType.floatArg(0, 1))
                .then(argument("fresnel", FloatArgumentType.floatArg(0, 1)).then(blend)))));
        root.then(literal("history").then(literal("auto").executes(c -> edit(c, target, (ctx,s) -> s.withHistory(PortalHistory.AUTO)))).then(literal("off").executes(c -> edit(c, target, (ctx, s) -> s.withHistory(PortalHistory.NONE))))
            .then(argument("fade", FloatArgumentType.floatArg(0, 10)).then(argument("halfLife", FloatArgumentType.floatArg(0, 30))
                .then(argument("shutter", FloatArgumentType.floatArg(0, 2)).executes(c -> edit(c, target, (ctx, s) ->
                    s.withHistory(new PortalHistory(value(ctx, "fade"), value(ctx, "halfLife"), value(ctx, "shutter")))))))));
        var params = argument("x", FloatArgumentType.floatArg(0, 1))
            .then(argument("y", FloatArgumentType.floatArg(0, 1))
            .then(argument("z", FloatArgumentType.floatArg(0, 1))
            .then(argument("w", FloatArgumentType.floatArg(0, 1)).executes(c -> edit(c, target, (ctx, s) ->
                s.withPackEffect(new PortalPackEffect(ResourceLocationArgument.getId(ctx, "effect"),
                    value(ctx, "x"), value(ctx, "y"), value(ctx, "z"), value(ctx, "w"))))))));
        root.then(literal("effect").then(literal("off").executes(c -> edit(c, target, (ctx, s) -> s.withPackEffect(PortalPackEffect.NONE))))
            .then(argument("effect", ResourceLocationArgument.id()).then(params)));
        root.then(literal("incidence").then(argument("start", FloatArgumentType.floatArg(0,90))
            .then(argument("end", FloatArgumentType.floatArg(0,90)).then(argument("density",FloatArgumentType.floatArg(0,1))
            .then(argument("cadence",FloatArgumentType.floatArg(0,1)).executes(c -> edit(c,target,(ctx,s) -> s.withQualityCurve(
                s.qualityCurve().withGrazing(new PortalQualityCurve.Grazing(value(ctx,"start"),value(ctx,"end"),value(ctx,"density"),value(ctx,"cadence")))))))))));
        var curve = literal("curve");
        for (var size : PortalQualityCurve.Size.values()) {
            curve.then(literal(size.name().toLowerCase(java.util.Locale.ROOT))
                .then(argument("area", FloatArgumentType.floatArg(0, 1)).then(argument("density", FloatArgumentType.floatArg(0, 1))
                .then(argument("ratio", FloatArgumentType.floatArg(0, 1)).then(argument("blur", FloatArgumentType.floatArg(0, 8))
                .executes(c -> edit(c, target, (ctx, s) -> s.withQualityCurve(s.qualityCurve().withPoint(size, new PortalQualityCurve.Point(
                    value(ctx, "area"), value(ctx, "density"), value(ctx, "ratio"), value(ctx, "blur")))))))))));
        }
        root.then(curve);
        return root;
    }

    private static float value(CommandContext<CommandSourceStack> c, String key) { return FloatArgumentType.getFloat(c, key); }

    static int rgb(String text) {
        if (!text.matches("[0-9A-Fa-f]{6}")) throw new IllegalArgumentException("Use six hex digits for RGB.");
        return Integer.parseInt(text, 16);
    }

    private interface Mutation {
        PortalRenderStyle apply(CommandContext<CommandSourceStack> context, PortalRenderStyle current);
    }

    private interface NumberField {
        PortalRenderStyle set(PortalRenderStyle style, float value);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> number(String field, float min, float max,
            Function<CommandContext<CommandSourceStack>, UUID> target, NumberField setter) {
        return literal(field).then(argument("value", FloatArgumentType.floatArg(min, max)).executes(c ->
            edit(c, target, (ctx, s) -> setter.set(s, FloatArgumentType.getFloat(ctx, "value")))));
    }

    private static int edit(CommandContext<CommandSourceStack> c, Function<CommandContext<CommandSourceStack>, UUID> target,
                            Mutation mutation) {
        var source = c.getSource();
        try {
            UUID id = target.apply(c);
            PortalService portals = OpticsPortalsApi.portals(source.getServer());
            PortalStyleState state = id == null ? portals.defaultRenderStyle() : portals.renderStyle(id);
            if (mutation != null) {
                var next = mutation.apply(c, state.style());
                if (id == null) state = portals.setDefaultRenderStyle(next == null ? PortalRenderStyle.ADAPTIVE : next);
                else state = next == null ? portals.resetRenderStyle(id) : portals.setRenderStyle(id, next);
            }
            String description = "Portal style " + (id == null ? "defaults" : id) + (state.inherited() ? " (inherited)" : "")
                + " revision " + state.baseRevision() + " " + PortalStyleCodec.write(state.style());
            String signal = state.instability().map(live -> "  " + live.controller() + " instability " + live.at(portals.gameTime())
                + " → " + live.to()).orElse("");
            source.sendSuccess(() -> Component.literal(description + signal), mutation != null);
            return 1;
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    static UUID nearest(CommandSourceStack source) {
        var id = nearestOrNull(source);
        if (id == null) throw new IllegalArgumentException("No portal within 32 blocks.");
        return id;
    }

    static UUID nearestOrNull(CommandSourceStack source) {
        var store = PortalStore.get(source.getServer());
        var dimension = source.getLevel().dimension().location();
        var eye = source.getPosition();
        double time = PortalStore.time(source.getServer());
        UUID nearest = null;
        double best = 32 * 32;
        for (var pair : store.pairs()) {
            for (var end : pair.second() == null ? java.util.List.of(pair.first()) : java.util.List.of(pair.first(), pair.second())) {
                if (!end.opening().dimension().equals(dimension)) continue;
                var pose = PortalPose.of(end, time);
                var offset = new org.joml.Vector3d(eye.x, eye.y, eye.z).sub(pose.center);
                double x = Math.max(0, Math.abs(offset.dot(pose.tangent)) - pose.halfWidth);
                double y = Math.max(0, Math.abs(offset.dot(pose.up)) - pose.halfHeight);
                double z = offset.dot(pose.normal);
                double d = x*x + y*y + z*z;
                if (d <= best) { best = d; nearest = end.id(); }
            }
        }
        for (var volume : store.volumesNear(dimension, eye.x, eye.y, eye.z, 32)) {
            double d = volume.volume().bounds().distanceToSqr(eye);
            if (d <= best) { best = d; nearest = volume.id(); }
        }
        for (var portal : store.authored()) {
            if (!portal.pose().dimension().location().equals(dimension)) continue;
            var shape = portal.blueprint();
            var local = portal.pose().localPoint(shape,eye);
            var hit = art.arcane.portalforge.api.BlueprintIntersection.first(shape,local,shape.localCenter());
            double d = hit == null ? local.distanceToSqr(shape.localCenter())
                : local.distanceToSqr(shape.localCenter()) * hit.fraction() * hit.fraction();
            if (d <= best) { best = d; nearest = portal.id(); }
        }
        return nearest;
    }
}
