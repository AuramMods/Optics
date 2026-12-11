package art.arcane.portalforge.api;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/**
 * Posted on {@code MinecraftForge.EVENT_BUS} before a player is moved through an endpoint. The server has already
 * checked that the player fits the shape at both ends and that the arrival is clear. Cancel the event to keep the
 * player on the entry side; they are returned to where the move started, as with a blocked exit.
 */
@Cancelable
public final class PortalTraverseEvent extends Event {
    private final ServerPlayer player;
    private final PortalPairInfo pair;
    private final PortalEndpointInfo entry;
    private final PortalEndpointInfo exit;
    private final ResourceKey<Level> destination;
    private final Vec3 arrival;
    private final float yaw;
    private final float pitch;

    public PortalTraverseEvent(ServerPlayer player, PortalPairInfo pair, PortalEndpointInfo entry, PortalEndpointInfo exit,
                               ResourceKey<Level> destination, Vec3 arrival, float yaw, float pitch) {
        this.player = player;
        this.pair = pair;
        this.entry = entry;
        this.exit = exit;
        this.destination = destination;
        this.arrival = arrival;
        this.yaw = yaw;
        this.pitch = pitch;
    }

    @Override
    public boolean isCancelable() {
        return true;
    }

    public ServerPlayer player() {
        return player;
    }

    public PortalPairInfo pair() {
        return pair;
    }

    public PortalEndpointInfo entry() {
        return entry;
    }

    public PortalEndpointInfo exit() {
        return exit;
    }

    public ResourceKey<Level> destination() {
        return destination;
    }

    /** The player's feet position at arrival. */
    public Vec3 arrival() {
        return arrival;
    }

    public float yaw() {
        return yaw;
    }

    public float pitch() {
        return pitch;
    }
}
