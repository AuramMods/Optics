package art.arcane.portalforge.api;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import java.util.Objects;
import java.util.UUID;

/** One named workshop object. A link names the peer's stable ID and a viewer camera names a physical block. */
public record AuthoredPortal(UUID id, String name, Kind kind, PortalBlueprint blueprint, boolean traversal,
                             PortalEdge edge, UUID peer, Camera camera, long revision, WorkshopPose pose, PortalMount mount) {
    public AuthoredPortal(UUID id, String name, Kind kind, PortalBlueprint blueprint, boolean traversal,
                          PortalEdge edge, UUID peer, Camera camera, long revision, WorkshopPose pose) {
        this(id, name, kind, blueprint, traversal, edge, peer, camera, revision, pose, null);
    }

    public enum Kind { PORTAL, MIRROR, VIEWER }

    public record Camera(ResourceKey<Level> dimension, BlockPos pos, float yaw, float pitch) {
        public Camera {
            Objects.requireNonNull(dimension);
            pos = pos.immutable();
            if (!Float.isFinite(yaw) || !Float.isFinite(pitch) || Math.abs(pitch) > 90)
                throw new IllegalArgumentException("Invalid camera direction.");
        }
        public Vec3 center() { return Vec3.atCenterOf(pos); }
    }

    public AuthoredPortal {
        Objects.requireNonNull(pose);
        Objects.requireNonNull(id);
        Objects.requireNonNull(kind);
        Objects.requireNonNull(blueprint);
        Objects.requireNonNull(edge);
        name = name.strip();
        if (name.isEmpty() || name.length() > 64 || name.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Enter a name of 1 to 64 printable characters.");
        if (kind != Kind.PORTAL && (traversal || peer != null) || kind != Kind.VIEWER && camera != null || id.equals(peer))
            throw new IllegalArgumentException("Invalid portal connection.");
    }

    public AuthoredPortal placed(WorkshopPose next) {
        return new AuthoredPortal(id, name, kind, blueprint, traversal, edge, peer, camera, revision, next, mount);
    }

    public AuthoredPortal anchored(WorkshopPose next, PortalMount anchor) {
        return new AuthoredPortal(id, name, kind, blueprint, traversal, edge, peer, camera, revision + 1, next, anchor);
    }

    public AuthoredPortal edit(String nextName, boolean travel, PortalEdge rim) {
        return new AuthoredPortal(id, nextName, kind, blueprint, travel, rim, peer, camera, revision + 1, pose, mount);
    }

    public AuthoredPortal flipped() {
        if (kind != Kind.PORTAL) throw new IllegalArgumentException("Only portals can flip their front.");
        return new AuthoredPortal(id, name, kind, blueprint.flipped(), traversal, edge, peer, camera, revision + 1, pose, mount);
    }

    public AuthoredPortal withPeer(UUID other) {
        return new AuthoredPortal(id, name, kind, blueprint, traversal, edge, other, camera, revision + 1, pose, mount);
    }

    public AuthoredPortal withCamera(Camera next) {
        return new AuthoredPortal(id, name, kind, blueprint, traversal, edge, peer, next, revision + 1, pose, mount);
    }
}
