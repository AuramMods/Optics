package art.arcane.portalforge.api;

import java.util.UUID;

/** An immutable view of one endpoint: its anchor opening and the motion that places it. */
public record PortalEndpointInfo(UUID id, PortalOpening opening, PortalMotion motion, PortalHostFace host) {
    public PortalEndpointInfo(UUID id, PortalOpening opening, PortalMotion motion) {
        this(id, opening, motion, null);
    }

    /** The placement at a game time. See {@link PortalService#gameTime()}. */
    public PortalPlacement placementAt(double tick) {
        return motion.at(tick);
    }
}
