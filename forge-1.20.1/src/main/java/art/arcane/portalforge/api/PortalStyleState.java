package art.arcane.portalforge.api;

import java.util.Optional;

/** A server snapshot. The base revision is independent of changes to the mod-driven signal. */
public record PortalStyleState(PortalRenderStyle style, boolean inherited, long baseRevision,
                               Optional<PortalInstability> instability, long signalRevision) {}
