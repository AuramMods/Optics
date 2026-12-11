package art.arcane.portalforge.api;

import net.minecraft.server.MinecraftServer;
import net.minecraftforge.eventbus.api.Event;

/**
 * Posted on {@code MinecraftForge.EVENT_BUS} on the server thread after a pair or mirror changes, whether the change
 * came from the API, a command or the wand.
 */
public abstract class PortalEvent extends Event {
    private final MinecraftServer server;
    private final PortalPairInfo pair;

    PortalEvent(MinecraftServer server, PortalPairInfo pair) {
        this.server = server;
        this.pair = pair;
    }

    public MinecraftServer server() {
        return server;
    }

    /** The pair after the change, or as it was before removal. */
    public PortalPairInfo pair() {
        return pair;
    }

    public static final class Created extends PortalEvent {
        public Created(MinecraftServer server, PortalPairInfo pair) {
            super(server, pair);
        }
    }

    /** The shape, edge, anchor or motion of an endpoint changed. */
    public static final class Changed extends PortalEvent {
        private final PortalPairInfo previous;

        public Changed(MinecraftServer server, PortalPairInfo previous, PortalPairInfo pair) {
            super(server, pair);
            this.previous = previous;
        }

        public PortalPairInfo previous() {
            return previous;
        }
    }

    public static final class Removed extends PortalEvent {
        public Removed(MinecraftServer server, PortalPairInfo pair) {
            super(server, pair);
        }
    }
}
