package art.arcane.portalforgeqa;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.logging.LogUtils;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Runs an actual Create train on a disposable straight graph, without a passenger or schedule. */
final class TrainFixture {
    private ServerLevel level;
    private Object manager;
    private Object train;
    private Object carriage;
    private Object graph;
    private List<Object> wheelPoints = List.of();
    private boolean drive;

    void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("opticsqa_train").requires(source -> source.hasPermission(2))
            .then(Commands.literal("create").then(Commands.argument("z", IntegerArgumentType.integer())
                .executes(context -> run(context.getSource(), () -> create(context.getSource().getLevel(),
                    IntegerArgumentType.getInteger(context, "z"))))))
            .then(Commands.literal("drive").executes(context -> {
                if (train == null) return 0;
                drive = true;
                return 1;
            }))
            .then(Commands.literal("park").executes(context -> run(context.getSource(), this::park)))
            .then(Commands.literal("spin").executes(context -> run(context.getSource(), this::spin)))
            .then(Commands.literal("stop").executes(context -> run(context.getSource(), this::stop))));
    }

    private static int run(net.minecraft.commands.CommandSourceStack source, Checked action) {
        try {
            action.run();
            return 1;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            LogUtils.getLogger().error("Create train fixture failed in {}", source.getLevel().dimension().location(), failure);
            return 0;
        }
    }

    void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.START || level == null || train == null
            || level.getServer() != event.getServer()) return;
        try {
            if (drive) {
                train.getClass().getField("speed").setDouble(train, 0.10);
                train.getClass().getField("targetSpeed").setDouble(train, 0.10);
                train.getClass().getField("manualTick").setBoolean(train, true);
            }
            if (event.getServer().getTickCount() % 20 == 0) {
                var dimension = invoke(carriage, "getDimensionalIfPresent",
                    new Class<?>[]{net.minecraft.resources.ResourceKey.class}, level.dimension());
                if (dimension != null) {
                    var anchor = dimension.getClass().getField("positionAnchor").get(dimension);
                    var entity = invoke(carriage, "anyAvailableEntity", new Class<?>[0]);
                    System.out.printf("OPTICS_TRAIN_QA dimension=%s anchor=%s live=%s%n",
                        level.dimension().location(), anchor, entity != null);
                }
            }
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not drive the Create train fixture", failure);
        }
    }

    @SuppressWarnings("unchecked")
    private void create(ServerLevel level, int z) throws ReflectiveOperationException {
        stop();
        this.level = level;
        var nodeLocation = type("graph.TrackNodeLocation");
        var node = type("graph.TrackNode");
        var edge = type("graph.TrackEdge");
        var trackMaterial = type("track.TrackMaterial");
        var graphType = type("graph.TrackGraph");
        graph = graphType.getConstructor().newInstance();
        var first = node(nodeLocation, node, level, 100, z, 1);
        var last = node(nodeLocation, node, level, 410, z, 2);
        invoke(graph, "addNode", new Class<?>[]{node}, first);
        invoke(graph, "addNode", new Class<?>[]{node}, last);
        var edgeConstructor = edge.getConstructor(node, node, type("track.BezierConnection"), trackMaterial);
        var material = trackMaterial.getField("ANDESITE").get(null);
        var outbound = edgeConstructor.newInstance(first, last, null, material);
        var inbound = edgeConstructor.newInstance(last, first, null, material);
        invoke(graph, "putConnection", new Class<?>[]{node, node, edge}, first, last, outbound);
        invoke(graph, "putConnection", new Class<?>[]{node, node, edge}, last, first, inbound);

        var registries = Class.forName("com.simibubi.create.Create").getField("RAILWAYS").get(null);
        manager = invoke(registries, "sided", new Class<?>[]{net.minecraft.world.level.LevelAccessor.class}, level);
        invoke(manager, "putGraphWithDefaultGroup", new Class<?>[]{graphType}, graph);
        var point = type("entity.TravellingPoint");
        var bogey = type("entity.CarriageBogey");
        var bogeyBlock = type("bogey.AbstractBogeyBlock");
        var blocksRegistry = Class.forName("com.simibubi.create.AllBlocks");
        var smallBogey = invoke(blocksRegistry.getField("SMALL_BOGEY").get(null), "get", new Class<?>[0]);
        var largeBogey = invoke(blocksRegistry.getField("LARGE_BOGEY").get(null), "get", new Class<?>[0]);
        var points = point.getConstructor(node, node, edge, double.class, boolean.class);
        var bogeys = bogey.getConstructor(bogeyBlock, boolean.class, CompoundTag.class, point, point);
        wheelPoints = List.of(points.newInstance(first, last, outbound, 64.0, false),
            points.newInstance(first, last, outbound, 62.0, false), points.newInstance(first, last, outbound, 58.0, false),
            points.newInstance(first, last, outbound, 56.0, false));
        var front = bogeys.newInstance(smallBogey, false, new CompoundTag(), wheelPoints.get(0), wheelPoints.get(1));
        var back = bogeys.newInstance(largeBogey, false, new CompoundTag(), wheelPoints.get(2), wheelPoints.get(3));
        var carriageType = type("entity.Carriage");
        carriage = carriageType.getConstructor(bogey, bogey, int.class).newInstance(front, back, 6);
        var trainType = type("entity.Train");
        var id = UUID.randomUUID();
        train = trainType.getConstructor(UUID.class, UUID.class, graphType, List.class, List.class, boolean.class)
            .newInstance(id, id, graph, List.of(carriage), List.of(), false);

        var contraptionType = type("entity.CarriageContraption");
        var contraption = contraptionType.getConstructor(Direction.class).newInstance(Direction.EAST);
        var blocks = (Map<BlockPos, StructureBlockInfo>) invoke(contraption, "getBlocks", new Class<?>[0]);
        // Create's east-facing assembly rotates this local +X span back along the rails.
        for (int along = -1; along <= 7; along++) {
            for (int across = -1; across <= 1; across++) {
                for (int y = 1; y <= 3; y++) {
                    var position = new BlockPos(along, y, across);
                    var block = y == 3 ? Blocks.MAGENTA_CONCRETE
                        : along == -1 ? Blocks.SEA_LANTERN : Blocks.YELLOW_CONCRETE;
                    blocks.put(position, new StructureBlockInfo(position, block.defaultBlockState(), null));
                }
            }
        }
        contraptionType.getField("anchor").set(contraption, BlockPos.ZERO);
        contraptionType.getField("bounds").set(contraption, new AABB(-1, 0, -1, 8, 4, 2));
        invoke(carriage, "setContraption", new Class<?>[]{Level.class, contraptionType}, level, contraption);
        invoke(carriage, "updateContraptionAnchors", new Class<?>[0]);
        trainType.getField("name").set(train, Component.literal("Optics QA train"));
        invoke(manager, "addTrain", new Class<?>[]{trainType}, train);
        System.out.println("OPTICS_TRAIN_QA created " + id + " at z=" + z);
    }

    private static Object node(Class<?> locationType, Class<?> nodeType, ServerLevel level, int x, int z, int id)
        throws ReflectiveOperationException {
        var location = locationType.getConstructor(double.class, double.class, double.class).newInstance((double) x, 81.0, z + 0.5);
        invoke(location, "in", new Class<?>[]{Level.class}, level);
        return nodeType.getConstructor(locationType, int.class, Vec3.class).newInstance(location, id, new Vec3(0, 1, 0));
    }

    private void park() throws ReflectiveOperationException {
        if (train == null) return;
        drive = false;
        train.getClass().getField("speed").setDouble(train, 0);
        train.getClass().getField("targetSpeed").setDouble(train, 0);
    }

    private void spin() throws ReflectiveOperationException {
        if (train == null) return;
        park();
        // Exercise normal wheel travel while keeping the parked carriage at the same pixel location.
        var selector = type("entity.TravellingPoint$ITrackSelector");
        for (var point : wheelPoints) {
            var position = point.getClass().getField("position");
            double parkedAt = position.getDouble(point);
            try {
                invoke(point, "travel", new Class<?>[]{graph.getClass(), double.class, selector}, graph, 0.32, null);
            } finally {
                position.setDouble(point, parkedAt);
            }
        }
        System.out.println("OPTICS_TRAIN_QA spun bogeys without translating the carriage");
    }

    private void stop() throws ReflectiveOperationException {
        if (train == null) return;
        invoke(manager, "removeTrain", new Class<?>[]{UUID.class}, train.getClass().getField("id").get(train));
        invoke(manager, "removeGraphAndGroup", new Class<?>[]{type("graph.TrackGraph")}, graph);
        train = null;
        wheelPoints = List.of();
        drive = false;
        System.out.println("OPTICS_TRAIN_QA removed");
    }

    private static Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName("com.simibubi.create.content.trains." + name);
    }

    private static Object invoke(Object target, String name, Class<?>[] parameters, Object... args)
        throws ReflectiveOperationException {
        return target.getClass().getMethod(name, parameters).invoke(target, args);
    }

    private interface Checked {
        void run() throws ReflectiveOperationException;
    }
}
