package art.arcane.portalforge.api;

import java.util.UUID;

/**
 * An immutable view of a linked pair or a mirror. Both ends of a pair share the shape and edge. A mirror has one
 * endpoint and {@code second} is null.
 */
public record PortalPairInfo(PortalEndpointInfo first, PortalEndpointInfo second, PortalShape shape, PortalEdge edge) {
    public boolean isMirror() {
        return second == null;
    }

    /** The endpoint with this ID, or null. */
    public PortalEndpointInfo endpoint(UUID id) {
        if (first.id().equals(id)) return first;
        return second != null && second.id().equals(id) ? second : null;
    }

    /** The endpoint seen through {@code id}: the other end of a pair, or the mirror itself. */
    public PortalEndpointInfo target(UUID id) {
        if (second == null) return first.id().equals(id) ? first : null;
        if (first.id().equals(id)) return second;
        return second.id().equals(id) ? first : null;
    }
}
