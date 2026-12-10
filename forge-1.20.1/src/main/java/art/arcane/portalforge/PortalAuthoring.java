package art.arcane.portalforge;

import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalCrossing;
import art.arcane.optics.shape.ShapeDescriptor;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.DimensionArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

final class PortalAuthoring {
    private static final String WAND_HELP = "Right-click opposite corners of opening A, then opening B. Sneak-right-click to reset.";

    private final Map<UUID, Selection> selections = new HashMap<>();

    void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(literal("optics").requires(PortalAuthoring::mayEdit)
            .then(literal("wand").executes(context -> {
                ServerPlayer player = context.getSource().getPlayerOrException();
                var stack = OpticsPortals.WAND.get().getDefaultInstance();
                if (!player.getInventory().add(stack)) {
                    player.drop(stack, false);
                }
                player.sendSystemMessage(Component.literal(WAND_HELP));
                return 1;
            }))
            .then(literal("reset").executes(context -> {
                reset(context.getSource().getPlayerOrException());
                return 1;
            }))
            .then(literal("list").executes(context -> {
                CommandSourceStack source = context.getSource();
                PortalStore store = PortalStore.get(source.getServer());
                source.sendSuccess(() -> Component.literal(store.pairCount() + " linked portal pair(s)."), false);
                return store.pairCount();
            }))
            .then(createCommand())
            .then(literal("inspect").executes(context -> inspect(context.getSource(), targeted(context.getSource())))
                .then(argument("id", UuidArgument.uuid())
                    .executes(context -> inspect(context.getSource(), UuidArgument.getUuid(context, "id")))))
            .then(literal("remove").executes(context -> remove(context.getSource(), targeted(context.getSource())))
                .then(argument("id", UuidArgument.uuid())
                    .executes(context -> remove(context.getSource(), UuidArgument.getUuid(context, "id")))))
            .then(edgeCommand())
            .then(literal("shape")
                .then(argument("id", UuidArgument.uuid()).then(shapeArgument(context -> UuidArgument.getUuid(context, "id"))))
                .then(literal("aim").then(shapeArgument(context -> targeted(context.getSource()))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> createCommand() {
        var height = argument("height", IntegerArgumentType.integer(1, PortalPair.Opening.MAX_SIDE))
            .executes(context -> createFromCommand(context, context.getSource().getLevel().dimension().location()))
            .then(literal("destination").then(argument("dimension", DimensionArgument.dimension())
                .executes(context -> createFromCommand(context,
                    DimensionArgument.getDimension(context, "dimension").dimension().location()))));
        var width = argument("width", IntegerArgumentType.integer(1, PortalPair.Opening.MAX_SIDE)).then(height);
        var exit = argument("exit", BlockPosArgument.blockPos()).then(facing("exit-facing").then(width));
        return literal("create").then(argument("entry", BlockPosArgument.blockPos())
            .then(facing("entry-facing").then(exit)));
    }

    private static int createFromCommand(CommandContext<CommandSourceStack> context, ResourceLocation destination)
        throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        int width = IntegerArgumentType.getInteger(context, "width");
        int height = IntegerArgumentType.getInteger(context, "height");
        ResourceLocation dimension = source.getLevel().dimension().location();
        try {
            var a = new PortalPair.Opening(dimension, BlockPosArgument.getBlockPos(context, "entry"),
                Direction.byName(StringArgumentType.getString(context, "entry-facing")), width, height);
            var b = new PortalPair.Opening(destination, BlockPosArgument.getBlockPos(context, "exit"),
                Direction.byName(StringArgumentType.getString(context, "exit-facing")), width, height);
            return create(source, a, b);
        } catch (IllegalArgumentException failure) {
            return fail(source, failure.getMessage());
        }
    }

    private static LiteralArgumentBuilder<CommandSourceStack> edgeCommand() {
        Function<CommandContext<CommandSourceStack>, UUID> aimed = context -> targeted(context.getSource());
        Function<CommandContext<CommandSourceStack>, UUID> identified = context -> UuidArgument.getUuid(context, "id");
        var id = argument("id", UuidArgument.uuid());
        return literal("edge").then(id.then(plain(identified)).then(wispy(identified)))
            .then(plain(aimed)).then(wispy(aimed));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> plain(Function<CommandContext<CommandSourceStack>, UUID> id) {
        return literal("plain").executes(context -> edge(context.getSource(), id.apply(context), 0, PortalAppearance.DEFAULT_SPEED));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> wispy(Function<CommandContext<CommandSourceStack>, UUID> id) {
        return literal("wispy").executes(context -> edge(context.getSource(), id.apply(context),
            PortalAppearance.DEFAULT_AMPLITUDE, PortalAppearance.DEFAULT_SPEED))
            .then(argument("amplitude", FloatArgumentType.floatArg(0, PortalAppearance.MAX_AMPLITUDE))
                .then(argument("speed", FloatArgumentType.floatArg(0, PortalAppearance.MAX_SPEED))
                    .executes(context -> edge(context.getSource(), id.apply(context),
                        FloatArgumentType.getFloat(context, "amplitude"), FloatArgumentType.getFloat(context, "speed")))));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> shapeArgument(
        Function<CommandContext<CommandSourceStack>, UUID> id) {
        return argument("descriptor", StringArgumentType.greedyString()).executes(context -> shape(context.getSource(),
            id.apply(context), StringArgumentType.getString(context, "descriptor")));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> facing(String name) {
        return argument(name, StringArgumentType.word())
            .suggests((context, builder) -> SharedSuggestionProvider.suggest(new String[]{"north", "south", "east", "west"}, builder));
    }

    static boolean mayEdit(CommandSourceStack source) {
        return source.hasPermission(2) || source.getEntity() instanceof ServerPlayer player && player.isCreative();
    }

    void select(ServerPlayer player, BlockPos clicked, Direction facing) {
        if (!facing.getAxis().isHorizontal()) {
            player.displayClientMessage(Component.literal("Click a wall face."), true);
            return;
        }
        ResourceLocation dimension = player.serverLevel().dimension().location();
        BlockPos cell = clicked.relative(facing);
        UUID playerId = player.getUUID();
        Selection selection = selections.getOrDefault(playerId, new Selection(null, null));
        Corner corner = selection.corner();
        String opening = selection.first() == null ? "A" : "B";
        if (corner == null) {
            selections.put(playerId, new Selection(selection.first(), new Corner(dimension, cell, facing)));
            player.displayClientMessage(Component.literal("Opening " + opening + ": click the opposite corner."), true);
            return;
        }
        if (!corner.dimension().equals(dimension) || corner.facing() != facing) {
            player.displayClientMessage(Component.literal("Choose a corner on the same face and in the same world."), true);
            return;
        }
        CommandSourceStack source = player.createCommandSourceStack();
        try {
            PortalPair.Opening complete = PortalPair.Opening.between(dimension, facing, corner.cell(), cell);
            if (selection.first() == null) {
                selections.put(playerId, new Selection(complete, null));
                player.displayClientMessage(Component.literal("Opening A selected. Choose both corners of opening B."), true);
            } else if (create(source, selection.first(), complete) != 0) {
                forget(player);
            }
        } catch (IllegalArgumentException failure) {
            fail(source, failure.getMessage());
        }
    }

    void reset(ServerPlayer player) {
        forget(player);
        player.displayClientMessage(Component.literal("Portal selection cleared."), true);
    }

    void forget(ServerPlayer player) {
        selections.remove(player.getUUID());
    }

    void clear() {
        selections.clear();
    }

    private static int create(CommandSourceStack source, PortalPair.Opening first, PortalPair.Opening second) {
        PortalPair pair = PortalStore.get(source.getServer()).create(source.getServer(), first, second, true);
        source.sendSuccess(() -> Component.literal("Linked portal " + pair.first().id() + " to " + pair.second().id() + "."), true);
        return 1;
    }

    private static UUID targeted(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            return null;
        }
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(player.getBlockReach()));
        Vec3 hit = source.getLevel().clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER,
            ClipContext.Fluid.NONE, player)).getLocation();
        PortalCrossing crossing = PortalStore.get(source.getServer()).registry().firstCrossing(
            source.getLevel().dimension().location(), new Vec3d(eye.x, eye.y, eye.z),
            new Vec3d(hit.x, hit.y, hit.z), null, null);
        return crossing == null ? null : crossing.portal().id();
    }

    private static int inspect(CommandSourceStack source, UUID id) {
        PortalPair pair = find(source, id);
        if (pair == null) {
            return 0;
        }
        var appearance = pair.appearance();
        source.sendSuccess(() -> describe(pair.first()).append("\n").append(describe(pair.second()))
            .append(pair.wispy() ? "\nEdge: wispy (amplitude " + appearance.amplitude() + ", speed " + appearance.speed() + ")"
                : "\nEdge: plain")
            .append("\nShape: " + appearance.shape().format()), false);
        return 1;
    }

    private static MutableComponent describe(PortalPair.End end) {
        return Component.literal(end.opening().describe() + " [" + end.id() + "]");
    }

    private static int remove(CommandSourceStack source, UUID id) {
        PortalPair pair = find(source, id);
        if (pair == null) {
            return 0;
        }
        PortalStore.get(source.getServer()).remove(pair);
        source.sendSuccess(() -> Component.literal("Removed linked portal " + pair.first().id() + "."), true);
        return 1;
    }

    private static int edge(CommandSourceStack source, UUID id, float amplitude, float speed) {
        PortalPair pair = find(source, id);
        if (pair == null) {
            return 0;
        }
        var appearance = new PortalAppearance(pair.appearance().shape(), amplitude, speed);
        PortalStore.get(source.getServer()).setAppearance(pair, appearance);
        source.sendSuccess(() -> Component.literal("Portal edge set to " + (appearance.wispy() ? "wispy." : "plain.")), true);
        return 1;
    }

    private static int shape(CommandSourceStack source, UUID id, String descriptor) {
        PortalPair pair = find(source, id);
        if (pair == null) return 0;
        try {
            var previous = pair.appearance();
            var appearance = new PortalAppearance(ShapeDescriptor.parse(descriptor), previous.amplitude(), previous.speed());
            PortalStore.get(source.getServer()).setAppearance(pair, appearance);
            source.sendSuccess(() -> Component.literal("Portal shape set to " + appearance.shape().format() + "."), true);
            return 1;
        } catch (IllegalArgumentException failure) {
            return fail(source, failure.getMessage());
        }
    }

    private static PortalPair find(CommandSourceStack source, UUID id) {
        PortalPair pair = id == null ? null : PortalStore.get(source.getServer()).find(id);
        if (pair == null) {
            fail(source, "No portal found. Aim at an opening or supply its ID.");
        }
        return pair;
    }

    private static int fail(CommandSourceStack source, String message) {
        source.sendFailure(Component.literal(message));
        return 0;
    }

    private record Corner(ResourceLocation dimension, BlockPos cell, Direction facing) {}

    private record Selection(PortalPair.Opening first, Corner corner) {}
}
