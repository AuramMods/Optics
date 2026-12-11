package art.arcane.portalforge.api;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/** Events for authored objects on MinecraftForge.EVENT_BUS, dispatched on the logical server. */
public abstract class WorkshopPortalEvent extends Event {
    private final MinecraftServer server;
    private final AuthoredPortal portal;
    protected WorkshopPortalEvent(MinecraftServer server,AuthoredPortal portal) { this.server=server; this.portal=portal; }
    public MinecraftServer server() { return server; }
    public AuthoredPortal portal() { return portal; }

    public static final class Created extends WorkshopPortalEvent {
        public Created(MinecraftServer server,AuthoredPortal portal) { super(server,portal); }
    }
    public static final class Changed extends WorkshopPortalEvent {
        public Changed(MinecraftServer server,AuthoredPortal portal) { super(server,portal); }
    }
    public static final class Removed extends WorkshopPortalEvent {
        public Removed(MinecraftServer server,AuthoredPortal portal) { super(server,portal); }
    }
    @Cancelable
    public static final class Traverse extends WorkshopPortalEvent {
        private final ServerPlayer player;
        private final AuthoredPortal exit;
        private final Vec3 arrival;
        public Traverse(ServerPlayer player,AuthoredPortal source,AuthoredPortal exit,Vec3 arrival) {
            super(player.server,source);
            this.player=player; this.exit=exit; this.arrival=arrival;
        }
        public ServerPlayer player() { return player; }
        public AuthoredPortal exit() { return exit; }
        public Vec3 arrival() { return arrival; }
    }
}
