package art.arcane.portalforge.api;

import net.minecraft.server.MinecraftServer;
import net.minecraftforge.eventbus.api.Event;
import java.util.Optional;
import java.util.UUID;

/** A committed change to an endpoint/volume or to the default (empty target). */
public final class PortalStyleEvent extends Event {
    private final MinecraftServer server;
    private final Optional<UUID> target;
    private final PortalStyleState before;
    private final PortalStyleState after;

    public PortalStyleEvent(MinecraftServer server, Optional<UUID> target, PortalStyleState before, PortalStyleState after) {
        this.server = server;
        this.target = target;
        this.before = before;
        this.after = after;
    }

    public MinecraftServer server() { return server; }
    public Optional<UUID> target() { return target; }
    public PortalStyleState before() { return before; }
    public PortalStyleState after() { return after; }
}
