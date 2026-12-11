package art.arcane.portalforge.api;

import art.arcane.portalforge.PortalServiceImpl;
import net.minecraft.server.MinecraftServer;

/**
 * Entry point for other mods. Everything in {@code art.arcane.portalforge.api} is stable public API. Other
 * packages in the Optics Portals jar, including the embedded Optics library under
 * {@code art.arcane.portalforge.internal}, can change in any release.
 *
 * <pre>{@code
 * PortalService portals = OpticsPortalsApi.portals(server);
 * var pair = portals.link(
 *     new PortalOpening(Level.OVERWORLD, new BlockPos(0, 80, 0), Direction.SOUTH, 3, 4),
 *     new PortalOpening(Level.NETHER, new BlockPos(10, 70, 4), Direction.NORTH, 3, 4),
 *     PortalShape.ellipse(1, 0.8), PortalEdge.WISPY);
 * portals.animate(pair.second().id(), PortalPlacement.offset(0, 4, 0).withRotation(45, 19, 0), 100);
 * }</pre>
 */
public final class OpticsPortalsApi {
    /** Version of the public API at compile time. Declare the required mod version in mods.toml. */
    public static final int VERSION = 1;

    private OpticsPortalsApi() {}

    public static PortalService portals(MinecraftServer server) {
        return PortalServiceImpl.of(server);
    }
}
