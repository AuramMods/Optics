package art.arcane.portalforge;

import art.arcane.portalforge.api.OpticsPortalsApi;
import art.arcane.portalforge.api.PortalEasing;
import art.arcane.portalforge.api.PortalEdge;
import art.arcane.portalforge.api.PortalMotion;
import art.arcane.portalforge.api.PortalOpening;
import art.arcane.portalforge.api.PortalPlacement;
import art.arcane.portalforge.api.PortalRepeat;
import art.arcane.portalforge.api.PortalShape;
import art.arcane.portalforge.api.PortalVolume;
import art.arcane.portalforge.api.PortalVolumeInfo;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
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
import net.minecraft.world.level.block.Rotation;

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
                int volumes = store.volumes().size();
                long mirrors = store.pairs().stream().filter(PortalPair::mirror).count();
                var message = Component.literal((store.pairCount() - mirrors) + " linked portal pair(s), "
                    + mirrors + " mirror(s), " + volumes + " volume portal(s), " + store.authored().size() + " workshop object(s).");
                for (var object : store.authored()) message.append("\n").append(describe(object));
                source.sendSuccess(() -> message, false);
                return store.pairCount() + volumes + store.authored().size();
            }))
            .then(PortalStyleCommands.command())
            .then(hostFace())
            .then(createCommand())
            .then(literal("inspect").executes(context -> inspect(context.getSource(), targeted(context.getSource())))
                .then(literal("aim").executes(context -> inspect(context.getSource(), targeted(context.getSource()))))
                .then(literal("nearest").executes(context -> inspect(context.getSource(), PortalStyleCommands.nearestOrNull(context.getSource()))))
                .then(argument("id", UuidArgument.uuid())
                    .executes(context -> inspect(context.getSource(), UuidArgument.getUuid(context, "id")))))
            .then(literal("remove").executes(context -> remove(context.getSource(), targeted(context.getSource())))
                .then(literal("aim").executes(context -> remove(context.getSource(), targeted(context.getSource()))))
                .then(literal("nearest").executes(context -> remove(context.getSource(), PortalStyleCommands.nearestOrNull(context.getSource()))))
                .then(argument("id", UuidArgument.uuid())
                    .executes(context -> remove(context.getSource(), UuidArgument.getUuid(context, "id")))))
            .then(edgeCommand())
            .then(literal("shape")
                .then(argument("id", UuidArgument.uuid()).then(shapeArgument(context -> UuidArgument.getUuid(context, "id"))))
                .then(literal("aim").then(shapeArgument(context -> targeted(context.getSource()))))
                .then(literal("nearest").then(shapeArgument(context -> nearest(context.getSource())))))
            .then(mirrorCommand())
            .then(targetedCommand("place", PortalAuthoring::placeArguments))
            .then(targetedCommand("animate", PortalAuthoring::animateArguments))
            .then(literal("rest")
                .then(literal("aim").executes(context -> place(context.getSource(), targeted(context.getSource()),
                    PortalPlacement.IDENTITY)))
                .then(literal("nearest").executes(context -> place(context.getSource(), nearest(context.getSource()),
                    PortalPlacement.IDENTITY)))
                .then(argument("id", UuidArgument.uuid()).executes(context -> place(context.getSource(),
                    UuidArgument.getUuid(context, "id"), PortalPlacement.IDENTITY))))
            .then(targetedCommand("move", PortalAuthoring::moveArguments))
            .then(volumeCommand()));
    }

    /**
     * {@code /optics volume create <from> <to> <dimension> <target> [rotation] [blocks|solid|live]} and the
     * {@code list}, {@code inspect}, {@code remove}, {@code refresh}, {@code retarget} and {@code live} subcommands.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> hostFace() {
        var command = literal("attach").requires(source -> source.hasPermission(2));
        for (boolean nearest : new boolean[]{true, false}) {
            ArgumentBuilder<CommandSourceStack, ?> target = nearest ? literal("nearest") : argument("id", UuidArgument.uuid());
            var pos = argument("host", BlockPosArgument.blockPos());
            for (var face : Direction.values()) {
                pos.then(literal(face.getName()).executes(ctx -> {
                    var source = ctx.getSource();
                    try {
                        var id = nearest ? PortalStyleCommands.nearest(source) : UuidArgument.getUuid(ctx, "id");
                        var block = BlockPosArgument.getLoadedBlockPos(ctx, "host");
                        OpticsPortalsApi.portals(source.getServer()).attachFace(id, source.getLevel().dimension(), block, face);
                        source.sendSuccess(() -> Component.literal("Attached " + id + " to " + face.getName() + " face at " + block.toShortString()), true);
                        return 1;
                    } catch (IllegalArgumentException e) {
                        source.sendFailure(Component.literal(e.getMessage()));
                        return 0;
                    }
                }));
            }
            command.then(target.then(pos));
        }
        return command;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> volumeCommand() {
        var mode = argument("mode", StringArgumentType.word())
            .suggests((context, builder) -> SharedSuggestionProvider.suggest(new String[]{"blocks", "solid", "live"}, builder))
            .executes(context -> createVolume(context, StringArgumentType.getString(context, "rotation"),
                StringArgumentType.getString(context, "mode")));
        var turn = rotationArgument("rotation")
            .executes(context -> createVolume(context, StringArgumentType.getString(context, "rotation"), "blocks"))
            .then(mode);
        var target = argument("target", BlockPosArgument.blockPos())
            .executes(context -> createVolume(context, "none", "blocks")).then(turn);
        var create = literal("create").then(argument("from", BlockPosArgument.blockPos())
            .then(argument("to", BlockPosArgument.blockPos())
                .then(argument("dimension", DimensionArgument.dimension()).then(target))));
        return literal("volume").then(create)
            .then(literal("list").executes(context -> listVolumes(context.getSource())))
            .then(volumeTargeted("inspect", id -> context -> inspectVolume(context.getSource(), id.apply(context))))
            .then(volumeTargeted("remove", id -> context -> removeVolume(context.getSource(), id.apply(context))))
            .then(volumeTargeted("refresh", id -> context -> refreshVolume(context.getSource(), id.apply(context))))
            .then(volumeSelector(literal("retarget"), id -> argument("dimension", DimensionArgument.dimension())
                .then(argument("target", BlockPosArgument.blockPos())
                    .executes(context -> retargetVolume(context, id.apply(context), "none"))
                    .then(rotationArgument("rotation").executes(context -> retargetVolume(context, id.apply(context),
                        StringArgumentType.getString(context, "rotation")))))))
            .then(volumeSelector(literal("live"), id -> argument("enabled", BoolArgumentType.bool())
                .executes(context -> liveVolume(context.getSource(), id.apply(context),
                    BoolArgumentType.getBool(context, "enabled")))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> volumeTargeted(String name,
        Function<Function<CommandContext<CommandSourceStack>, UUID>, com.mojang.brigadier.Command<CommandSourceStack>> command) {
        Function<CommandContext<CommandSourceStack>, UUID> nearest = context -> nearestVolume(context.getSource());
        Function<CommandContext<CommandSourceStack>, UUID> identified = context -> UuidArgument.getUuid(context, "id");
        return literal(name).then(literal("nearest").executes(command.apply(nearest)))
            .then(argument("id", UuidArgument.uuid()).executes(command.apply(identified)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> volumeSelector(LiteralArgumentBuilder<CommandSourceStack> root,
        Function<Function<CommandContext<CommandSourceStack>, UUID>, ArgumentBuilder<CommandSourceStack, ?>> arguments) {
        return root.then(literal("nearest").then(arguments.apply(context -> nearestVolume(context.getSource()))))
            .then(argument("id", UuidArgument.uuid()).then(arguments.apply(context -> UuidArgument.getUuid(context, "id"))));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> rotationArgument(String name) {
        return argument(name, StringArgumentType.word()).suggests((context, builder) -> SharedSuggestionProvider.suggest(
            java.util.Arrays.stream(Rotation.values()).map(Rotation::getSerializedName), builder));
    }

    private static Rotation rotation(String name) {
        for (var rotation : Rotation.values()) {
            if (rotation.getSerializedName().equalsIgnoreCase(name) || rotation.name().equalsIgnoreCase(name)) return rotation;
        }
        throw new IllegalArgumentException("Use none, clockwise_90, 180 or counterclockwise_90.");
    }

    private static int createVolume(CommandContext<CommandSourceStack> context, String turn, String mode)
        throws CommandSyntaxException {
        var source = context.getSource();
        try {
            var level = source.getLevel();
            var from = BlockPosArgument.getLoadedBlockPos(context, "from");
            var to = BlockPosArgument.getLoadedBlockPos(context, "to");
            var destination = DimensionArgument.getDimension(context, "dimension").dimension();
            var target = BlockPosArgument.getBlockPos(context, "target");
            var volume = switch (mode.toLowerCase(java.util.Locale.ROOT)) {
                case "solid" -> PortalVolume.box(level.dimension(), from, to);
                case "blocks", "live" -> PortalVolume.capture(level, from, to);
                default -> throw new IllegalArgumentException("Use blocks, solid or live.");
            };
            if (volume.isEmpty()) return fail(source, "There are no blocks in that box. Build the shape first or use solid.");
            var created = OpticsPortalsApi.portals(source.getServer()).volume(volume, destination, target, rotation(turn),
                mode.equalsIgnoreCase("live"));
            source.sendSuccess(() -> Component.literal("Created volume portal " + created.id() + " with "
                + volume.cellCount() + " block(s) and " + volume.faceCount() + " face(s)."), true);
            return 1;
        } catch (IllegalArgumentException failure) {
            return fail(source, failure.getMessage());
        }
    }

    private static int listVolumes(CommandSourceStack source) {
        var volumes = OpticsPortalsApi.portals(source.getServer()).volumes();
        var text = Component.literal(volumes.size() + " volume portal(s).");
        volumes.forEach(volume -> text.append("\n").append(describe(volume)));
        source.sendSuccess(() -> text, false);
        return volumes.size();
    }

    private static int inspectVolume(CommandSourceStack source, UUID id) {
        var volume = findVolume(source, id);
        if (volume == null) return 0;
        source.sendSuccess(() -> describe(volume), false);
        return 1;
    }

    private static int removeVolume(CommandSourceStack source, UUID id) {
        var volume = findVolume(source, id);
        if (volume == null) return 0;
        OpticsPortalsApi.portals(source.getServer()).remove(volume.id());
        source.sendSuccess(() -> Component.literal("Removed volume portal " + volume.id() + "."), true);
        return 1;
    }

    private static int refreshVolume(CommandSourceStack source, UUID id) {
        var volume = findVolume(source, id);
        if (volume == null) return 0;
        try {
            var box = volume.volume();
            var level = source.getServer().getLevel(box.dimension());
            if (level == null) return fail(source, "The volume's world is not loaded.");
            var captured = PortalVolume.capture(level, box.origin(), box.farCorner());
            var next = OpticsPortalsApi.portals(source.getServer()).reshape(volume.id(), captured);
            source.sendSuccess(() -> Component.literal("Volume portal " + next.id() + " now has "
                + next.volume().cellCount() + " block(s)."), true);
            return 1;
        } catch (IllegalArgumentException failure) {
            return fail(source, failure.getMessage());
        }
    }

    private static int retargetVolume(CommandContext<CommandSourceStack> context, UUID id, String turn)
        throws CommandSyntaxException {
        var source = context.getSource();
        var volume = findVolume(source, id);
        if (volume == null) return 0;
        try {
            var next = OpticsPortalsApi.portals(source.getServer()).retarget(volume.id(),
                DimensionArgument.getDimension(context, "dimension").dimension(),
                BlockPosArgument.getBlockPos(context, "target"), rotation(turn));
            source.sendSuccess(() -> describe(next), true);
            return 1;
        } catch (IllegalArgumentException failure) {
            return fail(source, failure.getMessage());
        }
    }

    private static int liveVolume(CommandSourceStack source, UUID id, boolean live) {
        var volume = findVolume(source, id);
        if (volume == null) return 0;
        OpticsPortalsApi.portals(source.getServer()).setLive(volume.id(), live);
        source.sendSuccess(() -> Component.literal("Volume portal " + volume.id()
            + (live ? " now follows its blocks." : " keeps its current blocks.")), true);
        return 1;
    }

    private static MutableComponent describe(PortalVolumeInfo info) {
        var box = info.volume();
        return Component.literal("Volume " + info.id() + ": " + box.dimension().location() + " "
            + box.origin().toShortString() + " to " + box.farCorner().toShortString() + ", " + box.cellCount()
            + " block(s), " + box.faceCount() + " face(s)\n  shows " + info.targetDimension().location() + " from "
            + info.targetOrigin().toShortString() + ", rotation " + info.rotation().getSerializedName()
            + (info.live() ? ", live" : ""));
    }

    /** The volume nearest the command's position, within 32 blocks of its box. */
    private static UUID nearestVolume(CommandSourceStack source) {
        return OpticsPortalsApi.portals(source.getServer()).volumesNear(source.getLevel().dimension(), source.getPosition(), 32)
            .stream().findFirst().map(PortalVolumeInfo::id).orElse(null);
    }

    private static PortalVolumeInfo findVolume(CommandSourceStack source, UUID id) {
        var volume = id == null ? null : OpticsPortalsApi.portals(source.getServer()).findVolume(id).orElse(null);
        if (volume == null) fail(source, "No volume portal found. Stand within 32 blocks of one or supply its ID.");
        return volume;
    }

    /** {@code /optics <name> aim ...} and {@code /optics <name> <endpoint-uuid> ...}. */
    private static LiteralArgumentBuilder<CommandSourceStack> targetedCommand(String name,
        Function<Function<CommandContext<CommandSourceStack>, UUID>, ArgumentBuilder<CommandSourceStack, ?>> arguments) {
        return literal(name)
            .then(literal("aim").then(arguments.apply(context -> targeted(context.getSource()))))
            .then(literal("nearest").then(arguments.apply(context -> nearest(context.getSource()))))
            .then(argument("id", UuidArgument.uuid()).then(arguments.apply(context -> UuidArgument.getUuid(context, "id"))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> mirrorCommand() {
        var height = argument("height", IntegerArgumentType.integer(1, PortalPair.Opening.MAX_SIDE)).executes(context -> {
            var source = context.getSource();
            try {
                var opening = new PortalOpening(source.getLevel().dimension(), BlockPosArgument.getBlockPos(context, "origin"),
                    facing(context, "facing"), IntegerArgumentType.getInteger(context, "width"),
                    IntegerArgumentType.getInteger(context, "height"));
                var mirror = OpticsPortalsApi.portals(source.getServer()).mirror(opening);
                source.sendSuccess(() -> Component.literal("Created mirror " + mirror.first().id() + "."), true);
                return 1;
            } catch (IllegalArgumentException failure) {
                return fail(source, failure.getMessage());
            }
        });
        return literal("mirror").then(argument("origin", BlockPosArgument.blockPos()).then(facing("facing")
            .then(argument("width", IntegerArgumentType.integer(1, PortalPair.Opening.MAX_SIDE)).then(height))));
    }

    private static ArgumentBuilder<CommandSourceStack, ?> placeArguments(Function<CommandContext<CommandSourceStack>, UUID> id) {
        return placement(context -> place(context.getSource(), id.apply(context), placement(context)));
    }

    private static ArgumentBuilder<CommandSourceStack, ?> animateArguments(Function<CommandContext<CommandSourceStack>, UUID> id) {
        var repeat = argument("repeat", StringArgumentType.word())
            .suggests((context, builder) -> SharedSuggestionProvider.suggest(names(PortalRepeat.values()), builder))
            .executes(context -> animate(context, id, StringArgumentType.getString(context, "easing"),
                StringArgumentType.getString(context, "repeat")));
        var easing = argument("easing", StringArgumentType.word())
            .suggests((context, builder) -> SharedSuggestionProvider.suggest(names(PortalEasing.values()), builder))
            .executes(context -> animate(context, id, StringArgumentType.getString(context, "easing"), "once"))
            .then(repeat);
        var ticks = argument("ticks", IntegerArgumentType.integer(0, PortalMotion.MAX_DURATION))
            .executes(context -> animate(context, id, "ease_in_out", "once")).then(easing);
        return placementThen(ticks);
    }

    private static ArgumentBuilder<CommandSourceStack, ?> moveArguments(Function<CommandContext<CommandSourceStack>, UUID> id) {
        return argument("origin", BlockPosArgument.blockPos()).then(facing("facing").executes(context -> {
            var source = context.getSource();
            try {
                var service = OpticsPortalsApi.portals(source.getServer());
                UUID endpoint = id.apply(context);
                var pair = service.find(endpoint).orElseThrow(() -> new IllegalArgumentException(
                    "No portal found. Aim at an opening or supply its ID."));
                var current = pair.endpoint(endpoint).opening();
                var opening = new PortalOpening(source.getLevel().dimension(), BlockPosArgument.getBlockPos(context, "origin"),
                    facing(context, "facing"), current.width(), current.height());
                service.move(endpoint, opening);
                source.sendSuccess(() -> Component.literal("Moved portal endpoint " + endpoint + "."), true);
                return 1;
            } catch (IllegalArgumentException failure) {
                return fail(source, failure.getMessage());
            }
        }));
    }

    /** {@code x y z [yaw pitch roll]} executing {@code command}. */
    private static ArgumentBuilder<CommandSourceStack, ?> placement(com.mojang.brigadier.Command<CommandSourceStack> command) {
        return offsets(rotation(argument("roll", angle()).executes(command)), command);
    }

    /** {@code x y z yaw pitch roll} followed by {@code then}. Brigadier builds children when attached, so attach bottom-up. */
    private static ArgumentBuilder<CommandSourceStack, ?> placementThen(ArgumentBuilder<CommandSourceStack, ?> then) {
        return offsets(rotation(argument("roll", angle()).then(then)), null);
    }

    private static ArgumentBuilder<CommandSourceStack, ?> rotation(ArgumentBuilder<CommandSourceStack, ?> roll) {
        return argument("yaw", angle()).then(argument("pitch", angle()).then(roll));
    }

    private static ArgumentBuilder<CommandSourceStack, ?> offsets(ArgumentBuilder<CommandSourceStack, ?> rotation,
                                                                   com.mojang.brigadier.Command<CommandSourceStack> command) {
        var z = argument("z", offset()).then(rotation);
        if (command != null) z.executes(command);
        return argument("x", offset()).then(argument("y", offset()).then(z));
    }

    private static DoubleArgumentType offset() {
        return DoubleArgumentType.doubleArg(-PortalPlacement.MAX_OFFSET, PortalPlacement.MAX_OFFSET);
    }

    private static FloatArgumentType angle() {
        return FloatArgumentType.floatArg(-PortalPlacement.MAX_ANGLE, PortalPlacement.MAX_ANGLE);
    }

    private static PortalPlacement placement(CommandContext<CommandSourceStack> context) {
        double x = DoubleArgumentType.getDouble(context, "x");
        double y = DoubleArgumentType.getDouble(context, "y");
        double z = DoubleArgumentType.getDouble(context, "z");
        float yaw = optionalFloat(context, "yaw");
        float pitch = optionalFloat(context, "pitch");
        float roll = optionalFloat(context, "roll");
        return new PortalPlacement(x, y, z, yaw, pitch, roll);
    }

    private static float optionalFloat(CommandContext<CommandSourceStack> context, String name) {
        try {
            return FloatArgumentType.getFloat(context, name);
        } catch (IllegalArgumentException missing) {
            return 0;
        }
    }

    private static int place(CommandSourceStack source, UUID id, PortalPlacement placement) {
        try {
            if (id == null) return fail(source, "No portal found. Aim at an opening or supply its ID.");
            OpticsPortalsApi.portals(source.getServer()).place(id, placement);
            source.sendSuccess(() -> Component.literal("Placed portal endpoint " + id + " at " + describe(placement) + "."), true);
            return 1;
        } catch (IllegalArgumentException failure) {
            return fail(source, failure.getMessage());
        }
    }

    private static int animate(CommandContext<CommandSourceStack> context, Function<CommandContext<CommandSourceStack>, UUID> id,
                               String easing, String repeat) {
        var source = context.getSource();
        try {
            UUID endpoint = id.apply(context);
            if (endpoint == null) return fail(source, "No portal found. Aim at an opening or supply its ID.");
            var target = placement(context);
            int ticks = IntegerArgumentType.getInteger(context, "ticks");
            OpticsPortalsApi.portals(source.getServer()).animate(endpoint, target, ticks,
                PortalEasing.valueOf(easing.toUpperCase(java.util.Locale.ROOT)),
                PortalRepeat.valueOf(repeat.toUpperCase(java.util.Locale.ROOT)));
            source.sendSuccess(() -> Component.literal("Animating portal endpoint " + endpoint + " to " + describe(target)
                + " over " + ticks + " ticks."), true);
            return 1;
        } catch (IllegalArgumentException failure) {
            return fail(source, failure.getMessage());
        }
    }

    private static String[] names(Enum<?>[] values) {
        return java.util.Arrays.stream(values).map(value -> value.name().toLowerCase(java.util.Locale.ROOT)).toArray(String[]::new);
    }

    private static String describe(PortalPlacement placement) {
        return "offset %.3f %.3f %.3f, yaw %.1f, pitch %.1f, roll %.1f".formatted(placement.x(), placement.y(),
            placement.z(), placement.yaw(), placement.pitch(), placement.roll());
    }

    private static Direction facing(CommandContext<CommandSourceStack> context, String name) {
        var facing = Direction.byName(StringArgumentType.getString(context, name));
        if (facing == null || !facing.getAxis().isHorizontal()) {
            throw new IllegalArgumentException("Use north, south, east or west.");
        }
        return facing;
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
                facing(context, "entry-facing"), width, height);
            var b = new PortalPair.Opening(destination, BlockPosArgument.getBlockPos(context, "exit"),
                facing(context, "exit-facing"), width, height);
            return create(source, a, b);
        } catch (IllegalArgumentException failure) {
            return fail(source, failure.getMessage());
        }
    }

    private static LiteralArgumentBuilder<CommandSourceStack> edgeCommand() {
        Function<CommandContext<CommandSourceStack>, UUID> aimed = context -> targeted(context.getSource());
        Function<CommandContext<CommandSourceStack>, UUID> identified = context -> UuidArgument.getUuid(context, "id");
        Function<CommandContext<CommandSourceStack>, UUID> nearest = context -> nearest(context.getSource());
        var id = argument("id", UuidArgument.uuid());
        return literal("edge").then(id.then(plain(identified)).then(wispy(identified)))
            .then(literal("nearest").then(plain(nearest)).then(wispy(nearest)))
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
        var pair = OpticsPortalsApi.portals(source.getServer()).link(PortalServiceImpl.opening(first),
            PortalServiceImpl.opening(second));
        source.sendSuccess(() -> Component.literal("Linked portal " + pair.first().id() + " to " + pair.second().id() + "."), true);
        return 1;
    }

    /** The endpoint whose opening is nearest the command's position, within 32 blocks. Works from command blocks. */
    private static UUID nearest(CommandSourceStack source) {
        var position = source.getPosition();
        return OpticsPortalsApi.portals(source.getServer()).near(source.getLevel().dimension(), position, 32).stream()
            .flatMap(pair -> java.util.stream.Stream.of(pair.first(), pair.second()))
            .filter(end -> end != null && end.opening().dimension().equals(source.getLevel().dimension()))
            .min(java.util.Comparator.comparingDouble(end -> position.distanceToSqr(
                net.minecraft.world.phys.Vec3.atLowerCornerOf(end.opening().origin()))))
            .map(art.arcane.portalforge.api.PortalEndpointInfo::id).orElse(null);
    }

    private static UUID targeted(CommandSourceStack source) {
        return source.getEntity() instanceof ServerPlayer player ? PortalServiceImpl.aimed(player) : null;
    }

    private static MutableComponent describe(art.arcane.portalforge.api.AuthoredPortal portal) {
        return Component.literal(portal.name() + " (" + portal.kind().name().toLowerCase(java.util.Locale.ROOT) + ") ["
            + portal.id() + "] " + portal.pose().dimension().location() + " " + BlockPos.containing(portal.pose().center()).toShortString());
    }

    private static int inspect(CommandSourceStack source, UUID id) {
        if (id != null) {
            var store = PortalStore.get(source.getServer());
            var authored = store.authored(id);
            if (authored != null) {
                source.sendSuccess(() -> describe(authored), false);
                return 1;
            }
            if (store.volume(id) != null) return inspectVolume(source, id);
        }
        PortalPair pair = find(source, id);
        if (pair == null) {
            return 0;
        }
        var appearance = pair.appearance();
        var ends = pair.mirror() ? describe(pair.first()).append("\nMirror")
            : describe(pair.first()).append("\n").append(describe(pair.second()));
        source.sendSuccess(() -> ends
            .append(pair.wispy() ? "\nEdge: wispy (amplitude " + appearance.amplitude() + ", speed " + appearance.speed() + ")"
                : "\nEdge: plain")
            .append("\nShape: " + appearance.shape().format()), false);
        return 1;
    }

    private static MutableComponent describe(PortalPair.End end) {
        var motion = end.motion();
        String placement = motion.isRest() ? "" : motion.durationTicks() == 0 ? "\n  placed at " + describe(motion.to())
            : "\n  animating from " + describe(motion.from()) + " to " + describe(motion.to()) + " over "
            + motion.durationTicks() + " ticks (" + motion.easing().name().toLowerCase(java.util.Locale.ROOT) + ", "
            + motion.repeat().name().toLowerCase(java.util.Locale.ROOT) + ")";
        String host = end.host() == null ? "" : "\n  view-only " + end.host().face().getName() + " face of " + end.host().block();
        return Component.literal(end.opening().describe() + " [" + end.id() + "]" + placement + host);
    }

    private static int remove(CommandSourceStack source, UUID id) {
        var store = PortalStore.get(source.getServer());
        var pair = id == null ? null : store.find(id);
        var object = id == null ? null : store.authored(id);
        if (id == null || !OpticsPortalsApi.portals(source.getServer()).remove(id))
            return fail(source, "No portal found. Aim at an opening or supply its ID.");
        String label = object != null ? object.kind().name().toLowerCase(java.util.Locale.ROOT) + " " + object.name() + " " + id
            : pair == null ? "volume portal " + id : (pair.mirror() ? "mirror " : "linked portal ") + pair.first().id();
        source.sendSuccess(() -> Component.literal("Removed " + label + "."), true);
        return 1;
    }

    private static int edge(CommandSourceStack source, UUID id, float amplitude, float speed) {
        PortalPair pair = find(source, id);
        if (pair == null) {
            return 0;
        }
        var edge = new PortalEdge(amplitude, speed);
        OpticsPortalsApi.portals(source.getServer()).setEdge(id, edge);
        source.sendSuccess(() -> Component.literal("Portal edge set to " + (edge.isWispy() ? "wispy." : "plain.")), true);
        return 1;
    }

    private static int shape(CommandSourceStack source, UUID id, String descriptor) {
        PortalPair pair = find(source, id);
        if (pair == null) return 0;
        try {
            var shape = PortalShape.parse(descriptor);
            OpticsPortalsApi.portals(source.getServer()).setShape(id, shape);
            source.sendSuccess(() -> Component.literal("Portal shape set to " + shape.descriptor() + "."), true);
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
