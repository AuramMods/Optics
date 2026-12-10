package art.arcane.portalforge;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;

import java.lang.reflect.Method;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** Shares server-authorized destination areas with optional scene providers. */
final class PortalSceneDemand {
    private static final String WEATHER = "art.arcane.auram.weather.OverworldWeather";
    private static final Method PRECIPITATION = findApi(WEATHER, "portalPrecipitation", ServerLevel.class, BlockPos.class);
    private final Map<ServerPlayer, Map<ResourceLocation, Set<ChunkPos>>> sent = new IdentityHashMap<>();
    private final List<Method> feeds = Stream.of(
        findApi("me.cortex.voxy.server.ServerLodService", "setPortalViews", ServerPlayer.class, Map.class),
        findApi(WEATHER, "setPortalViews", ServerPlayer.class, Map.class)).filter(method -> method != null).toList();

    void refresh(ServerPlayer player, List<PortalViews.Root> watched) {
        if (feeds.isEmpty()) return;
        var areas = new LinkedHashMap<ResourceLocation, Set<ChunkPos>>();
        for (var view : watched) {
            var exit = view.target().opening();
            areas.computeIfAbsent(exit.dimension(), ignored -> new LinkedHashSet<>()).add(new ChunkPos(exit.origin()));
        }
        if (areas.equals(sent.getOrDefault(player, Map.of()))) return;
        send(player, areas);
        if (areas.isEmpty()) sent.remove(player);
        else sent.put(player, areas);
    }

    void forget(ServerPlayer player) {
        if (sent.remove(player) != null) send(player, Map.of());
    }

    void clear() {
        sent.clear();
    }

    private void send(ServerPlayer player, Map<ResourceLocation, Set<ChunkPos>> areas) {
        for (var feed : feeds) {
            try {
                feed.invoke(null, player, areas);
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Could not publish portal destinations to " + feed.getDeclaringClass().getName(), failure);
            }
        }
    }

    static float precipitation(ServerLevel level, BlockPos position, float fallback) {
        if (PRECIPITATION == null) return fallback;
        try {
            float sampled = (float) PRECIPITATION.invoke(null, level, position);
            return Float.isFinite(sampled) ? sampled : fallback;
        } catch (ReflectiveOperationException failure) {
            LogUtils.getLogger().error("Could not sample destination precipitation", failure);
            return fallback;
        }
    }

    private static Method findApi(String provider, String method, Class<?>... parameters) {
        try {
            return Class.forName(provider, false, PortalSceneDemand.class.getClassLoader()).getMethod(method, parameters);
        } catch (ClassNotFoundException | NoSuchMethodException absent) {
            return null;
        }
    }
}
