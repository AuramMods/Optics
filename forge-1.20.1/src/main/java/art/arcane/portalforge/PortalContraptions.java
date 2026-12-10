package art.arcane.portalforge;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** Streams Create's loaded contraption geometry once and samples its authoritative pose separately. */
final class PortalContraptions {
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
        CHANNEL.messageBuilder(Frame.class, 1, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(Frame::write)
            .decoder(Frame::read)
            .consumerMainThread((frame, context) -> {
                ClientPortalActors.frame(frame);
                context.get().setPacketHandled(true);
            }).add();
    }

    void refresh(ServerPlayer observer, List<PortalViews.Root> watched) {
        if (Api.CREATE == null || !CHANNEL.isRemotePresent(observer.connection.connection)
            || watched.isEmpty() && !observers.containsKey(observer)) return;
        var state = observers.computeIfAbsent(observer, ignored -> new Observer());
        var regions = new HashSet<Region>();
        var actors = new LinkedHashMap<UUID, Entity>();
        var server = observer.serverLevel().getServer();
        for (var view : watched) {
            var opening = view.target().opening();
            var dimension = ResourceKey.create(Registries.DIMENSION, opening.dimension());
            var level = server.getLevel(dimension);
            if (level == null || !regions.add(new Region(level, opening.origin()))) continue;
            var center = Vec3.atCenterOf(opening.origin());
            var region = new AABB(center, center).inflate(RANGE, 64, RANGE);
            level.getEntitiesOfClass(Api.CREATE.type(), region, Entity::isAlive).stream()
                .sorted(Comparator.comparingDouble(entity -> entity.distanceToSqr(center)))
                .limit(MAX_ACTORS - actors.size()).forEach(entity -> actors.putIfAbsent(entity.getUUID(), entity));
            if (actors.size() == MAX_ACTORS || regions.size() == MAX_REGIONS) break;
        }
        var poses = new ArrayList<Pose>();
        int newShapes = 2;
        for (var entity : actors.values()) {
            var shape = shape(entity, server.getTickCount());
            if (shape == null) continue;
            if (state.shapes.getOrDefault(shape.entity(), -1L) != shape.revision()) {
                if (newShapes == 0) continue;
                send(observer, shape);
                state.shapes.put(shape.entity(), shape.revision());
                newShapes--;
            }
            poses.add(pose(entity, shape.revision()));
        }
        state.shapes.keySet().retainAll(actors.keySet());
        if (!state.poses.equals(poses)) {
            state.poses = List.copyOf(poses);
            send(observer, new Frame(server.getTickCount(), state.poses));
        }
        if (actors.isEmpty() && poses.isEmpty()) observers.remove(observer);
    }

    void forget(ServerPlayer observer) {
        var state = observers.remove(observer);
        if (state != null && !state.poses.isEmpty() && CHANNEL.isRemotePresent(observer.connection.connection)) {
            send(observer, new Frame(observer.serverLevel().getServer().getTickCount(), List.of()));
        }
    }

    void clear() {
        observers.clear();
        shapes.clear();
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

    record Shape(UUID entity, long revision, List<Part> parts) {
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

    record Pose(UUID entity, ResourceLocation dimension, long revision, Vec3 origin, Quaternionf rotation, int light) {
        void write(FriendlyByteBuf buffer) {
            buffer.writeUUID(entity).writeResourceLocation(dimension).writeVarLong(revision);
            buffer.writeDouble(origin.x).writeDouble(origin.y).writeDouble(origin.z);
            buffer.writeFloat(rotation.x).writeFloat(rotation.y).writeFloat(rotation.z).writeFloat(rotation.w);
            buffer.writeByte(light);
        }

        static Pose read(FriendlyByteBuf buffer) {
            var id = buffer.readUUID();
            var dimension = buffer.readResourceLocation();
            long revision = buffer.readVarLong();
            var position = new Vec3(buffer.readDouble(), buffer.readDouble(), buffer.readDouble());
            var rotation = new Quaternionf(buffer.readFloat(), buffer.readFloat(), buffer.readFloat(), buffer.readFloat());
            if (!rotation.isFinite() || !Double.isFinite(position.lengthSqr())) {
                throw new IllegalArgumentException("Invalid portal contraption pose");
            }
            return new Pose(id, dimension, revision, position, rotation, buffer.readUnsignedByte());
        }
    }

    record Frame(int tick, List<Pose> poses) {
        void write(FriendlyByteBuf buffer) {
            buffer.writeVarInt(tick).writeVarInt(poses.size());
            poses.forEach(pose -> pose.write(buffer));
        }

        static Frame read(FriendlyByteBuf buffer) {
            int tick = buffer.readVarInt();
            int size = count(buffer, MAX_ACTORS);
            var poses = new ArrayList<Pose>(size);
            for (int i = 0; i < size; i++) poses.add(Pose.read(buffer));
            return new Frame(tick, List.copyOf(poses));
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
