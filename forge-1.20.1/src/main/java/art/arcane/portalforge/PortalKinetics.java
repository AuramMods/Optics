package art.arcane.portalforge;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/** Server motion for rotary Create blocks whose models are already streamed in portal sections. */
final class PortalKinetics {
    private static final String VERSION = "1";
    private static final int CELLS = 16 * 16 * 16;
    private static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder
        .named(ResourceLocation.tryParse(OpticsPortals.ID + ":kinetics"))
        .networkProtocolVersion(() -> VERSION)
        .clientAcceptedVersions(NetworkRegistry.acceptMissingOr(VERSION))
        .serverAcceptedVersions(NetworkRegistry.acceptMissingOr(VERSION))
        .simpleChannel();

    PortalKinetics() {
        CHANNEL.messageBuilder(Frame.class, 0, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(Frame::write)
            .decoder(Frame::read)
            .consumerMainThread((frame, context) -> {
                ClientPortalViews.updateKinetics(frame);
                context.get().setPacketHandled(true);
            }).add();
    }

    static boolean rotor(BlockState state) {
        return state.getBlock() == CreateModels.SHAFT || state.getBlock() == CreateModels.COG
            || state.getBlock() == CreateModels.LARGE_COG;
    }

    static int cell(BlockPos position) {
        return (position.getY() & 15) << 8 | (position.getZ() & 15) << 4 | (position.getX() & 15);
    }

    Map<Integer, Motion> capture(LevelChunk chunk, SectionPos section) {
        if (ServerCreate.API == null || chunk.getBlockEntities().isEmpty()) return Map.of();
        Map<Integer, Motion> result = new HashMap<>();
        for (var entity : chunk.getBlockEntities().values()) {
            var position = entity.getBlockPos();
            var state = entity.getBlockState();
            if (SectionPos.blockToSectionCoord(position.getY()) != section.y() || !rotor(state)
                || !ServerCreate.API.type().isInstance(entity)) continue;
            var axis = state.getValue(BlockStateProperties.AXIS);
            try {
                float speed = (float) ServerCreate.API.speed().invoke(entity);
                int offset = (int) ServerCreate.API.offset().invoke(entity, axis);
                if (Float.isFinite(speed) && (speed != 0.0F || offset != 0)) {
                    result.put(cell(position), new Motion(Block.getId(state), speed, offset));
                }
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Could not sample Create rotation at " + position, failure);
            }
        }
        return Map.copyOf(result);
    }

    void send(ServerPlayer player, Frame frame) {
        if (CHANNEL.isRemotePresent(player.connection.connection)) {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), frame);
        }
    }

    record Motion(int state, float speed, int offset) {
        float angle(long tick, float partial) {
            return (float) Math.toRadians(((tick + (double) partial) * speed * 0.3D + offset) % 360.0D);
        }
    }

    record Frame(PortalSection.Key key, Map<Integer, Motion> motion) {
        void write(FriendlyByteBuf buffer) {
            key.write(buffer);
            buffer.writeVarInt(motion.size());
            motion.forEach((cell, actor) -> {
                buffer.writeShort(cell);
                buffer.writeVarInt(actor.state());
                buffer.writeFloat(actor.speed());
                buffer.writeVarInt(actor.offset());
            });
        }

        static Frame read(FriendlyByteBuf buffer) {
            var key = PortalSection.Key.read(buffer);
            int count = buffer.readVarInt();
            if (count < 0 || count > CELLS) throw new IllegalArgumentException("Invalid portal rotor count " + count);
            Map<Integer, Motion> motion = new HashMap<>();
            for (int i = 0; i < count; i++) {
                int cell = buffer.readUnsignedShort();
                var actor = new Motion(buffer.readVarInt(), buffer.readFloat(), buffer.readVarInt());
                if (cell >= CELLS || !Float.isFinite(actor.speed()) || motion.putIfAbsent(cell, actor) != null) {
                    throw new IllegalArgumentException("Invalid portal rotor at " + cell);
                }
            }
            return new Frame(key, Map.copyOf(motion));
        }
    }

    private static final class CreateModels {
        private static final Block SHAFT = block("create:shaft");
        private static final Block COG = block("create:cogwheel");
        private static final Block LARGE_COG = block("create:large_cogwheel");

        private static Block block(String name) {
            return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.tryParse(name)).orElse(null);
        }
    }

    private record ServerCreate(Class<?> type, Method speed, Method offset) {
        private static final ServerCreate API = find();

        private static ServerCreate find() {
            try {
                var type = Class.forName("com.simibubi.create.content.kinetics.base.KineticBlockEntity");
                return new ServerCreate(type, type.getMethod("getSpeed"), type.getMethod("getRotationAngleOffset", Direction.Axis.class));
            } catch (ClassNotFoundException absent) {
                return null;
            } catch (NoSuchMethodException incompatible) {
                throw new IllegalStateException("Create kinetic API is incompatible with Optics", incompatible);
            }
        }
    }
}
