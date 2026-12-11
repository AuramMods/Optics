package art.arcane.portalforge.api;

import net.minecraft.server.MinecraftServer;
import net.minecraftforge.eventbus.api.Event;

/**
 * Posted on {@code MinecraftForge.EVENT_BUS} on the server thread after a volume portal changes, including live
 * volumes re-reading their blocks.
 */
public abstract class PortalVolumeEvent extends Event {
    private final MinecraftServer server;
    private final PortalVolumeInfo volume;

    PortalVolumeEvent(MinecraftServer server, PortalVolumeInfo volume) {
        this.server = server;
        this.volume = volume;
    }

    public MinecraftServer server() {
        return server;
    }

    /** The volume after the change, or as it was before removal. */
    public PortalVolumeInfo volume() {
        return volume;
    }

    public static final class Created extends PortalVolumeEvent {
        public Created(MinecraftServer server, PortalVolumeInfo volume) {
            super(server, volume);
        }
    }

    /** The cells, the target or the live flag changed. */
    public static final class Changed extends PortalVolumeEvent {
        private final PortalVolumeInfo previous;

        public Changed(MinecraftServer server, PortalVolumeInfo previous, PortalVolumeInfo volume) {
            super(server, volume);
            this.previous = previous;
        }

        public PortalVolumeInfo previous() {
            return previous;
        }
    }

    public static final class Removed extends PortalVolumeEvent {
        public Removed(MinecraftServer server, PortalVolumeInfo volume) {
            super(server, volume);
        }
    }
}
