package art.arcane.portalforge.api;

import java.util.UUID;

/** An immutable view of one endpoint: its anchor opening and the motion that places it. */
public record PortalEndpointInfo(UUID id, PortalOpening opening, PortalMotion motion) {
    /** The placement at a game time. See {@link PortalService#gameTime()}. */
    public PortalPlacement placementAt(double tick) {
        return motion.at(tick);
    }
}
