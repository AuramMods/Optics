package art.arcane.portalforge;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import org.joml.Matrix3f;
import org.joml.Quaternionf;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** Streams Create's loaded contraption geometry once and samples its authoritative pose separately. */
final class PortalContraptions {
    static boolean machinery(Entity entity) {
        return Api.CREATE != null && Api.CREATE.type().isInstance(entity);
    }

    private static final String VERSION = "1";
    private static final int MAX_ACTORS = 32;
    private static final int MAX_BLOCKS = 4096;
    private static final int MAX_REGIONS = 8;
    private static final double RANGE = 192;
    private static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder
        .named(ResourceLocation.tryParse(OpticsPortals.ID + ":contraptions"))
        .networkProtocolVersion(() -> VERSION)
        .clientAcceptedVersions(NetworkRegistry.acceptMissingOr(VERSION))
        .serverAcceptedVersions(NetworkRegistry.acceptMissingOr(VERSION))
        .simpleChannel();

    private static final SimpleChannel BOGEYS = NetworkRegistry.ChannelBuilder
        .named(ResourceLocation.tryParse(OpticsPortals.ID + ":train_bogeys"))
        .networkProtocolVersion(() -> VERSION)
        .clientAcceptedVersions(NetworkRegistry.acceptMissingOr(VERSION))
        .serverAcceptedVersions(NetworkRegistry.acceptMissingOr(VERSION))
        .simpleChannel();

    private static final SimpleChannel ANIMATION = NetworkRegistry.ChannelBuilder
        .named(ResourceLocation.tryParse(OpticsPortals.ID + ":actor_animation"))
        .networkProtocolVersion(() -> VERSION)
        .clientAcceptedVersions(NetworkRegistry.acceptMissingOr(VERSION))
        .serverAcceptedVersions(NetworkRegistry.acceptMissingOr(VERSION))
        .simpleChannel();

    private final PortalCreateCarriages trains = new PortalCreateCarriages();
    private final Map<Entity, Captured> shapes = new WeakHashMap<>();
    private final Map<ServerPlayer, Observer> observers = new IdentityHashMap<>();
    private long revision;

    PortalContraptions() {
        CHANNEL.messageBuilder(Shape.class, 0, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(Shape::write)
            .decoder(Shape::read)
            .consumerMainThread((shape, context) -> {
                ClientPortalActors.shape(shape);
                context.get().setPacketHandled(true);
            }).add();
        BOGEYS.messageBuilder(BogeyShape.class, 0, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(BogeyShape::write)
            .decoder(BogeyShape::read)
            .consumerMainThread((bogey, context) -> {
                ClientPortalActors.shape(bogey.shape());
                context.get().setPacketHandled(true);
            }).add();
        CHANNEL.messageBuilder(Frame.class, 1, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(Frame::write)
            .decoder(Frame::read)
            .consumerMainThread((frame, context) -> {
                ClientPortalActors.frame(frame);
                context.get().setPacketHandled(true);
            }).add();
        ANIMATION.messageBuilder(AnimatedFrame.class, 0, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(AnimatedFrame::write)
            .decoder(AnimatedFrame::read)
            .consumerMainThread((frame, context) -> {
                ClientPortalActors.frame(frame.frame());
                context.get().setPacketHandled(true);
            }).add();
    }

    void refresh(ServerPlayer observer, List<PortalViews.Root> watched) {
        if (Api.CREATE == null || !CHANNEL.isRemotePresent(observer.connection.connection)
            || watched.isEmpty() && ShipTracking.scene(observer).isEmpty() && !observers.containsKey(observer)) return;
        var state = observers.computeIfAbsent(observer, ignored -> new Observer());
        var regions = new HashSet<Region>();
        var loaded = new LinkedHashMap<UUID, Entity>();
        var areas = new LinkedHashMap<ServerLevel, List<AABB>>();
        var server = observer.serverLevel().getServer();
        for (var view : watched) {
            var opening = view.target().opening();
            var dimension = ResourceKey.create(Registries.DIMENSION, opening.dimension());
            var level = server.getLevel(dimension);
            var block = view.destinationBlock(server.overworld().getGameTime());
            if (level == null || !regions.add(new Region(level, block))) continue;
            var center = Vec3.atCenterOf(block);
            var region = new AABB(center, center).inflate(RANGE, 64, RANGE);
            areas.computeIfAbsent(level, ignored -> new ArrayList<>()).add(region);
            level.getEntitiesOfClass(Api.CREATE.type(), region, Entity::isAlive).stream()
                .sorted(Comparator.comparingDouble(entity -> entity.distanceToSqr(center)))
                .limit(MAX_ACTORS - loaded.size()).forEach(entity -> loaded.putIfAbsent(entity.getUUID(), entity));
            if (regions.size() == MAX_REGIONS) break;
        }
        var actors = new LinkedHashMap<UUID, PortalCreateCarriages.Actor>();
        var carriers = new HashMap<UUID, ResourceLocation>();
        for (var level : new LinkedHashSet<>(ShipTracking.scene(observer).values())) {
            for (var ship : ShipTracking.ships(observer, level)) {
                var region = new AABB(ship.origin()).inflate(128);
                for (var entity : level.getEntitiesOfClass(Api.CREATE.type(), region, Entity::isAlive)) {
                    if (loaded.size() >= MAX_ACTORS) break;
                    var owner = art.arcane.portalforge.api.PortalShips.containing(level, entity.blockPosition());
                    if (owner == null || !ship.id().equals(owner.id())) continue;
                    loaded.put(entity.getUUID(), entity);
                    carriers.put(entity.getUUID(), ShipTracking.mesh(ship.id()));
                }
            }
        }
        boolean bogeys = BOGEYS.isRemotePresent(observer.connection.connection);
        boolean animation = ANIMATION.isRemotePresent(observer.connection.connection);
        for (var area : areas.entrySet()) {
            var regionsInStorage = PortalActorFrames.queryRegions(area.getKey().dimension().location(), area.getValue());
            for (var actor : trains.sample(area.getKey(), regionsInStorage, MAX_ACTORS - actors.size(), bogeys, animation)) {
                actors.put(actor.shape().entity(), actor);
                if (actor.liveActor() != null) loaded.remove(actor.liveActor());
            }
        }
        for (var entity : loaded.values()) {
            if (actors.size() == MAX_ACTORS) break;
            var shape = shape(entity, server.getTickCount());
            if (shape != null) {
                var pose = pose(entity, shape.revision());
                var carrier = carriers.get(entity.getUUID());
                if (carrier != null) pose = new Pose(pose.entity(), carrier, pose.revision(), pose.origin(), pose.rotation(), pose.light());
                actors.put(shape.entity(), new PortalCreateCarriages.Actor(shape, pose, null));
            }
        }

        var poses = new ArrayList<Pose>();
        int newShapes = 2;
        for (var actor : actors.values()) {
            var shape = actor.shape();
            if (state.shapes.getOrDefault(shape.entity(), -1L) != shape.revision()) {
                if (newShapes == 0) continue;
                if (shape.bogey() != null) {
                    BOGEYS.send(PacketDistributor.PLAYER.with(() -> observer), new BogeyShape(shape));
                } else {
                    send(observer, shape);
                }
                state.shapes.put(shape.entity(), shape.revision());
                newShapes--;
            }
            poses.add(actor.pose());
        }
        state.shapes.keySet().retainAll(actors.keySet());
        if (!state.poses.equals(poses)) {
            state.poses = List.copyOf(poses);
            sendFrame(observer, new Frame(server.getTickCount(), state.poses), animation);
        }
        if (actors.isEmpty() && poses.isEmpty()) observers.remove(observer);
    }

    void forget(ServerPlayer observer) {
        var state = observers.remove(observer);
        if (state != null && !state.poses.isEmpty() && CHANNEL.isRemotePresent(observer.connection.connection)) {
            sendFrame(observer, new Frame(observer.serverLevel().getServer().getTickCount(), List.of()),
                ANIMATION.isRemotePresent(observer.connection.connection));
        }
    }

    private static void sendFrame(ServerPlayer observer, Frame frame, boolean animation) {
        if (animation) {
            ANIMATION.send(PacketDistributor.PLAYER.with(() -> observer), new AnimatedFrame(frame));
        } else {
            send(observer, frame);
        }
    }

    void clear() {
        observers.clear();
        shapes.clear();
        trains.clear();
    }

    private Shape shape(Entity entity, int tick) {
        try {
            Object contraption = Api.CREATE.contraption().invoke(entity);
            if (contraption == null) return null;
            var cached = shapes.get(entity);
            if (cached != null && cached.source().get() == contraption && tick - cached.tick() < 20) return cached.shape();
            var blocks = (Map<?, ?>) Api.CREATE.blocks().invoke(contraption);
            if (blocks.isEmpty() || blocks.size() > MAX_BLOCKS) return null;
            var parts = new ArrayList<Part>(blocks.size());
            for (var value : blocks.values()) {
                var block = (StructureTemplate.StructureBlockInfo) value;
                if (!block.state().isAir()) parts.add(new Part(block.pos(), Block.getId(block.state())));
            }
            parts.sort(Comparator.comparing(Part::position));
            Shape shape = cached != null && cached.shape().parts().equals(parts) ? cached.shape()
                : new Shape(entity.getUUID(), ++revision, List.copyOf(parts));
            shapes.put(entity, new Captured(new WeakReference<>(contraption), tick, shape));
            return shape;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not capture Create contraption " + entity.getUUID(), failure);
        }
    }

    private static Pose pose(Entity entity, long revision) {
        try {
            var origin = worldPosition(entity, Vec3.ZERO);
            var x = worldPosition(entity, new Vec3(1, 0, 0)).subtract(origin);
            var y = worldPosition(entity, new Vec3(0, 1, 0)).subtract(origin);
            var z = worldPosition(entity, new Vec3(0, 0, 1)).subtract(origin);
            var matrix = new Matrix3f((float) x.x, (float) x.y, (float) x.z, (float) y.x, (float) y.y, (float) y.z,
                (float) z.x, (float) z.y, (float) z.z);
            var rotation = new Quaternionf().setFromNormalized(matrix);
            var level = entity.level();
            var position = entity.blockPosition();
            int light = level.getBrightness(LightLayer.BLOCK, position) | level.getBrightness(LightLayer.SKY, position) << 4;
            return new Pose(entity.getUUID(), level.dimension().location(), revision, origin, rotation, light);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not sample pose for Create contraption " + entity.getUUID(), failure);
        }
    }

    private static Vec3 worldPosition(Entity entity, Vec3 local) throws ReflectiveOperationException {
        return (Vec3) Api.CREATE.worldPosition().invoke(entity, local, 1.0F);
    }

    private static void send(ServerPlayer observer, Object message) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> observer), message);
    }

    private record Region(ServerLevel level, BlockPos center) {}
    private record Captured(WeakReference<Object> source, int tick, Shape shape) {}

    private static final class Observer {
        private final Map<UUID, Long> shapes = new HashMap<>();
        private List<Pose> poses = List.of();
    }

    record Part(BlockPos position, int state) {}

    record Shape(UUID entity, long revision, List<Part> parts, BogeyStyle bogey) {
        Shape(UUID entity, long revision, List<Part> parts) {
            this(entity, revision, parts, null);
        }

        void write(FriendlyByteBuf buffer) {
            buffer.writeUUID(entity).writeVarLong(revision).writeVarInt(parts.size());
            parts.forEach(part -> buffer.writeBlockPos(part.position()).writeVarInt(part.state()));
        }

        static Shape read(FriendlyByteBuf buffer) {
            var id = buffer.readUUID();
            long revision = buffer.readVarLong();
            int size = count(buffer, MAX_BLOCKS);
            var parts = new ArrayList<Part>(size);
            for (int i = 0; i < size; i++) parts.add(new Part(buffer.readBlockPos(), buffer.readVarInt()));
            return new Shape(id, revision, List.copyOf(parts));
        }
    }

    record BogeyStyle(ResourceLocation style, ResourceLocation size, CompoundTag data) {}

    private record BogeyShape(Shape shape) {
        void write(FriendlyByteBuf buffer) {
            var bogey = shape.bogey();
            buffer.writeUUID(shape.entity()).writeVarLong(shape.revision());
            buffer.writeResourceLocation(bogey.style()).writeResourceLocation(bogey.size()).writeNbt(bogey.data());
        }

        static BogeyShape read(FriendlyByteBuf buffer) {
            var id = buffer.readUUID();
            long revision = buffer.readVarLong();
            var bogey = new BogeyStyle(buffer.readResourceLocation(), buffer.readResourceLocation(), buffer.readNbt());
            return new BogeyShape(new Shape(id, revision, List.of(), bogey));
        }
    }

    record Pose(UUID entity, ResourceLocation dimension, long revision, Vec3 origin, Quaternionf rotation, int light,
                double wheelAngle) {
        Pose(UUID entity, ResourceLocation dimension, long revision, Vec3 origin, Quaternionf rotation, int light) {
            this(entity, dimension, revision, origin, rotation, light, 0);
        }

        void write(FriendlyByteBuf buffer, boolean animation) {
            buffer.writeUUID(entity).writeResourceLocation(dimension).writeVarLong(revision);
            buffer.writeDouble(origin.x).writeDouble(origin.y).writeDouble(origin.z);
            buffer.writeFloat(rotation.x).writeFloat(rotation.y).writeFloat(rotation.z).writeFloat(rotation.w);
            buffer.writeByte(light);
            if (animation) buffer.writeDouble(wheelAngle);
        }

        static Pose read(FriendlyByteBuf buffer, boolean animation) {
            var id = buffer.readUUID();
            var dimension = buffer.readResourceLocation();
            long revision = buffer.readVarLong();
            var position = new Vec3(buffer.readDouble(), buffer.readDouble(), buffer.readDouble());
            var rotation = new Quaternionf(buffer.readFloat(), buffer.readFloat(), buffer.readFloat(), buffer.readFloat());
            int light = buffer.readUnsignedByte();
            double wheelAngle = animation ? buffer.readDouble() : 0;
            if (!rotation.isFinite() || !Double.isFinite(position.lengthSqr()) || !Double.isFinite(wheelAngle)) {
                throw new IllegalArgumentException("Invalid portal contraption pose");
            }
            return new Pose(id, dimension, revision, position, rotation, light, wheelAngle);
        }
    }

    record Frame(int tick, List<Pose> poses) {
        void write(FriendlyByteBuf buffer) {
            write(buffer, false);
        }

        private void write(FriendlyByteBuf buffer, boolean animation) {
            buffer.writeVarInt(tick).writeVarInt(poses.size());
            poses.forEach(pose -> pose.write(buffer, animation));
        }

        static Frame read(FriendlyByteBuf buffer) {
            return read(buffer, false);
        }

        private static Frame read(FriendlyByteBuf buffer, boolean animation) {
            int tick = buffer.readVarInt();
            int size = count(buffer, MAX_ACTORS);
            var poses = new ArrayList<Pose>(size);
            for (int i = 0; i < size; i++) poses.add(Pose.read(buffer, animation));
            return new Frame(tick, List.copyOf(poses));
        }
    }

    private record AnimatedFrame(Frame frame) {
        void write(FriendlyByteBuf buffer) {
            frame.write(buffer, true);
        }

        static AnimatedFrame read(FriendlyByteBuf buffer) {
            return new AnimatedFrame(Frame.read(buffer, true));
        }
    }

    private static int count(FriendlyByteBuf buffer, int limit) {
        int count = buffer.readVarInt();
        if (count < 0 || count > limit) throw new IllegalArgumentException("Invalid portal contraption count " + count);
        return count;
    }

    private record Api(Class<? extends Entity> type, Method contraption, Method blocks, Method worldPosition) {
        private static final Api CREATE = find();

        private static Api find() {
            try {
                var type = Class.forName("com.simibubi.create.content.contraptions.AbstractContraptionEntity")
                    .asSubclass(Entity.class);
                var contraption = type.getMethod("getContraption");
                return new Api(type, contraption, contraption.getReturnType().getMethod("getBlocks"),
                    type.getMethod("toGlobalVector", Vec3.class, float.class));
            } catch (ClassNotFoundException absent) {
                return null;
            } catch (NoSuchMethodException incompatible) {
                throw new IllegalStateException("Create contraption API is incompatible with Optics", incompatible);
            }
        }
    }
}
