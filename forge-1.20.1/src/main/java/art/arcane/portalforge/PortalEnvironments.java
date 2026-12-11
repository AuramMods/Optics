package art.arcane.portalforge;

import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.stream.EnvironmentStateCodec;
import art.arcane.optics.stream.ViewStreamProtocolException;
import art.arcane.optics.stream.ViewStreamReader;
import art.arcane.optics.stream.ViewStreamWriter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;

/** Destination weather, time and dimension data, shared by observers of the same endpoint. */
final class PortalEnvironments {
    private static final String VERSION = "1";
    private static final int UPDATE_TICKS = 20;
    private final SimpleChannel channel = NetworkRegistry.ChannelBuilder
        .named(ResourceLocation.tryParse(OpticsPortals.ID + ":environment"))
        .networkProtocolVersion(() -> VERSION)
        .clientAcceptedVersions(NetworkRegistry.acceptMissingOr(VERSION))
        .serverAcceptedVersions(NetworkRegistry.acceptMissingOr(VERSION))
        .simpleChannel();

    private final Map<UUID, Capture> captures = new HashMap<>();
    private final Map<ServerPlayer, Map<UUID, Sample>> sent = new IdentityHashMap<>();
    private int tick;

    private record Capture(Sample sample, int tick) {}

    PortalEnvironments() {
        channel.messageBuilder(Sample.class, 0, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(Sample::write)
            .decoder(Sample::read)
            .consumerMainThread((sample, context) -> {
                ClientPortalViews.updateEnvironment(sample);
                context.get().setPacketHandled(true);
            }).add();
    }

    void refresh(ServerPlayer player, Iterable<PortalViews.Root> active) {
        if (!channel.isRemotePresent(player.connection.connection)) {
            return;
        }
        var server = player.serverLevel().getServer();
        Map<UUID, Sample> previous = sent.getOrDefault(player, Map.of());
        Map<UUID, Sample> current = new HashMap<>();
        for (var root : active) {
            var target = root.target();
            var opening = target.opening();
            var world = server.getLevel(ResourceKey.create(Registries.DIMENSION, opening.dimension()));
            if (world == null) {
                continue;
            }
            Capture captured = captures.get(target.id());
            if (captured == null || !captured.sample().state().world().dimensionKey().equals(opening.dimension().toString())
                || tick - captured.tick() >= UPDATE_TICKS) {
                BlockPos position = root.destinationBlock(world.getGameTime());
                if (root.workshop() == null && root.volume() == null) position = position.offset(center(opening).subtract(opening.origin()));
                var chunk = world.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(position.getX()),
                    SectionPos.blockToSectionCoord(position.getZ()));
                if (chunk == null) {
                    continue;
                }
                captured = new Capture(capture(target.id(), world, position), tick);
                captures.put(target.id(), captured);
            }
            Sample sample = captured.sample();
            current.put(target.id(), sample);
            if (previous.get(target.id()) != sample) {
                channel.send(PacketDistributor.PLAYER.with(() -> player), sample);
            }
        }
        if (current.isEmpty()) {
            sent.remove(player);
        } else {
            sent.put(player, current);
        }
    }

    void tick() {
        if (++tick % UPDATE_TICKS == 0) {
            captures.values().removeIf(capture -> tick - capture.tick() > 2 * UPDATE_TICKS);
        }
    }

    private static BlockPos center(PortalPair.Opening opening) {
        boolean alongX = opening.facing().getStepZ() != 0;
        return opening.origin().offset(alongX ? opening.width() / 2 : 0, opening.height() / 2,
            alongX ? 0 : opening.width() / 2);
    }

    void forget(ServerPlayer player) {
        sent.remove(player);
    }

    void clear() {
        sent.clear();
        captures.clear();
        tick = 0;
    }

    private static Sample capture(UUID target, ServerLevel level, BlockPos position) {
        var type = level.dimensionType();
        var effects = type.effectsLocation();
        var holder = level.getBiome(position);
        var biome = holder.value();
        boolean nether = effects.equals(BuiltinDimensionTypes.NETHER_EFFECTS);
        var skybox = effects.equals(BuiltinDimensionTypes.END_EFFECTS) ? EnvironmentState.Skybox.END
            : type.hasSkyLight() ? EnvironmentState.Skybox.OVERWORLD : EnvironmentState.Skybox.NONE;
        float angle = type.timeOfDay(level.getDayTime()) * Mth.TWO_PI;
        float rain = PortalSceneDemand.precipitation(level, position, level.getRainLevel(1.0F));
        float thunder = level.getThunderLevel(1.0F);
        float daylight = Mth.clamp(Mth.cos(angle) * 2.0F + 0.5F, 0.0F, 1.0F);
        float clearSky = daylight * (1.0F - 0.45F * rain) * (1.0F - 0.25F * thunder);
        float starBrightness = (1.0F - daylight) * (1.0F - rain);
        float sunrise = Math.max(0.0F, 1.0F - Math.abs(Mth.cos(angle)) * 5.0F);
        var fog = color(biome.getFogColor());
        float fogEnd = nether ? 96.0F : level.getServer().getPlayerList().getViewDistance() * 16.0F;
        var ambient = new EnvironmentState.Color(type.ambientLight(), type.ambientLight(), type.ambientLight());
        var sky = new EnvironmentState.Sky(skybox, angle, angle + Mth.PI, angle, starBrightness,
            new EnvironmentState.ColorAlpha(1.0F, 0.42F, 0.17F, sunrise), color(biome.getSkyColor()),
            level.getMoonPhase(), rain, thunder);
        var state = new EnvironmentState(level.getGameTime(), sky,
            new EnvironmentState.Fog(fog, nether ? 10.0F : 0.0F, fogEnd, fogEnd, 2048.0F,
                color(biome.getWaterFogColor()), 0.0F, 96.0F),
            new EnvironmentState.Lighting(color(0xFFD88C), 0.1F + clearSky * 0.9F, color(biome.getSkyColor()), ambient),
            new EnvironmentState.Clouds(new EnvironmentState.ColorAlpha(1.0F, 1.0F, 1.0F, clearSky), 192.0F),
            OpticTransform.IDENTITY,
            new EnvironmentState.Dimension(type.minY(), type.height(), type.hasSkyLight(),
                nether ? EnvironmentState.CardinalLighting.NETHER : EnvironmentState.CardinalLighting.DEFAULT,
                level.isFlat() ? type.minY() : 63.0, false),
            new EnvironmentState.World(level.dimension().location().toString(), level.getDayTime(),
                holder.unwrapKey().orElseThrow().location().toString(), level.getSeaLevel(),
                level.getBrightness(LightLayer.BLOCK, position), level.getBrightness(LightLayer.SKY, position),
                type.logicalHeight(), type.hasCeiling(), type.ambientLight(), EnvironmentState.EyeMedium.NONE,
                type.hasFixedTime()), 1.0F);
        return new Sample(target, effects, state);
    }

    private static EnvironmentState.Color color(int rgb) {
        return new EnvironmentState.Color((rgb >> 16 & 255) / 255.0F, (rgb >> 8 & 255) / 255.0F, (rgb & 255) / 255.0F);
    }

    record Sample(UUID target, ResourceLocation effects, EnvironmentState state) {
        void write(FriendlyByteBuf buffer) {
            buffer.writeUUID(target).writeResourceLocation(effects);
            var payload = new ViewStreamWriter();
            try {
                EnvironmentStateCodec.write(payload, state);
                buffer.writeByteArray(payload.toByteArray());
            } catch (ViewStreamProtocolException failure) {
                throw new IllegalArgumentException("Cannot encode portal environment " + target, failure);
            }
        }

        static Sample read(FriendlyByteBuf buffer) {
            var target = buffer.readUUID();
            var effects = buffer.readResourceLocation();
            var payload = new ViewStreamReader(buffer.readByteArray(1024));
            try {
                var state = EnvironmentStateCodec.read(payload);
                payload.expectEnd();
                return new Sample(target, effects, state);
            } catch (ViewStreamProtocolException failure) {
                throw new IllegalArgumentException("Invalid portal environment " + target, failure);
            }
        }
    }
}
