package art.arcane.portalforge.api;

import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.eventbus.api.Event;

import java.util.UUID;

public final class PortalShipRemoved extends Event {
    private final ServerLevel level;
    private final UUID vessel;

    public PortalShipRemoved(ServerLevel level, UUID vessel) {
        this.level = level;
        this.vessel = vessel;
    }

    public ServerLevel level() { return level; }
    public UUID vessel() { return vessel; }
}
