package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalShips;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import org.joml.Vector3dc;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class ShipTracking {
    private static final int MAX_SHIPS = 16;
    private static final Map<ServerPlayer, Set<Vector3dc>> observers = new IdentityHashMap<>();

    private ShipTracking() {}

    public static boolean watches(Player player, Vector3dc position) {
        var ships = observers.get(player);
        return ships != null && ships.contains(position);
    }

    static void refresh(ServerPlayer player, List<PortalViews.Root> roots, List<PortalViews.Root> watched) {
        if (!PortalShips.available()) return;
        var dimension = player.level().dimension().location();
        Set<UUID> ids = new LinkedHashSet<>();
        for (var root : roots) {
            var target = root.target().opening();
            if (target.mount() != null && target.dimension().equals(dimension)) ids.add(target.mount().vessel());
        }
        for (var root : watched) {
            if (ids.size() >= MAX_SHIPS) break;
            var target = root.target().opening();
            if (!target.dimension().equals(dimension)) continue;
            if (target.mount() != null) ids.add(target.mount().vessel());
            var bounds = new AABB(root.destinationBlock(player.level().getGameTime())).inflate(96);
            for (var ship : PortalShips.intersecting(player.level(), bounds)) {
                ids.add(ship.id());
                if (ids.size() >= MAX_SHIPS) break;
            }
        }
        if (ids.isEmpty()) forget(player);
        else Native.subscribe(player, ids);
    }

    static void forget(ServerPlayer player) { observers.remove(player); }
    static void clear() { observers.clear(); }

    private static final class Native {
        static void subscribe(ServerPlayer player, Set<UUID> ids) {
            var container = SubLevelContainer.getContainer(player.level());
            Set<Vector3dc> positions = Collections.newSetFromMap(new IdentityHashMap<>());
            if (container != null) for (var id : ids) {
                var ship = container.getSubLevel(id);
                if (ship != null && !ship.isRemoved()) positions.add(ship.logicalPose().position());
                if (positions.size() >= MAX_SHIPS) break;
            }
            observers.put(player, positions);
        }
    }
}
