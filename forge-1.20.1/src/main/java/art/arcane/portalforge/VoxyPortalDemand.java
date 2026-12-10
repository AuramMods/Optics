package art.arcane.portalforge;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;

import java.lang.reflect.Method;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Passes server-authorized destination areas to Neo-Voxy when its scoped stream API is installed. */
final class VoxyPortalDemand {
    private final Map<ServerPlayer, Map<ResourceLocation, Set<ChunkPos>>> sent = new IdentityHashMap<>();
    private final Method update = findApi();

    void refresh(ServerPlayer player, List<PortalViews.Root> watched) {
        if (update == null) return;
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
        try {
            update.invoke(null, player, areas);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not publish Voxy portal destinations", failure);
        }
    }

    private static Method findApi() {
        try {
            return Class.forName("me.cortex.voxy.server.ServerLodService", false, VoxyPortalDemand.class.getClassLoader())
                .getMethod("setPortalViews", ServerPlayer.class, Map.class);
        } catch (ClassNotFoundException | NoSuchMethodException absent) {
            return null;
        }
    }
}
