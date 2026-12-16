package art.arcane.portalforge.api;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Creates and changes Optics portals on a running server. Get it from {@link OpticsPortalsApi#portals}. Call it on
 * the server thread. Changes are saved with the world, sent to nearby players, and posted as {@link PortalEvent}s.
 *
 * <p>Methods that take an endpoint ID accept either end of a pair. They throw {@link IllegalArgumentException} with
 * a readable message when the endpoint is unknown or a value is out of range.
 *
 * <p>Volume portals are a separate kind: a set of blocks whose surface shows the destination from any side. They are
 * view-only and have their own IDs, events and methods.
 */
public interface PortalService {
    /** Create from an immutable selection. Terrain conversion is performed by the wand only. */
    AuthoredPortal createAuthored(String name, AuthoredPortal.Kind kind, PortalBlueprint blueprint, boolean traversal, PortalEdge edge);
    Optional<AuthoredPortal> findAuthored(UUID id);
    List<AuthoredPortal> authored();
    AuthoredPortal editAuthored(UUID id, long revision, String name, boolean traversal, PortalEdge edge);
    AuthoredPortal flipAuthored(UUID id, long revision);
    /** Change both ends atomically. Pass null for the second ID to disconnect. */
    void linkAuthored(UUID id, long revision, UUID other, long otherRevision);
    /** Start an eye-relative wand grab on the logical server. The player needs creative/operator access and a wand. */
    void pickUpAuthored(net.minecraft.server.level.ServerPlayer builder, UUID id);

    /** Settle the player's grab at its current server pose. Returns false if the player has no grab. */
    boolean placeHeld(net.minecraft.server.level.ServerPlayer builder);

    Optional<UUID> heldPortal(net.minecraft.server.level.ServerPlayer builder);

    AuthoredPortal placeAuthored(UUID id, WorkshopPose pose);
    AuthoredPortal aimCamera(UUID viewer, AuthoredPortal.Camera camera);

    /** Resolved style and separately revisioned mod signal for a source endpoint or a volume. */
    PortalStyleState renderStyle(UUID id);
    PortalStyleState defaultRenderStyle();
    PortalStyleState setDefaultRenderStyle(PortalRenderStyle style);
    PortalStyleState setRenderStyle(UUID id, PortalRenderStyle style);
    PortalStyleState resetRenderStyle(UUID id);
    void setPairRenderStyle(UUID endpoint, PortalRenderStyle style);

    /** A timed signal can be sent once, interpolated locally and resumed after a world save. */
    PortalStyleState setInstability(UUID id, PortalInstability signal);
    PortalStyleState clearInstability(UUID id);

    /** Links two openings. The view and travel go both ways. The default edge is {@link PortalEdge#WISPY}. */
    default PortalPairInfo link(PortalOpening first, PortalOpening second) {
        return link(first, second, PortalShape.FULL, PortalEdge.WISPY);
    }

    PortalPairInfo link(PortalOpening first, PortalOpening second, PortalShape shape, PortalEdge edge);

    /**
     * Makes a mirror: one endpoint that shows its own side reflected across its plane. Players do not travel
     * through mirrors. Build it against a wall, since the space behind the plane is not blocked.
     */
    default PortalPairInfo mirror(PortalOpening opening) {
        return mirror(opening, PortalShape.FULL, PortalEdge.PLAIN);
    }

    PortalPairInfo mirror(PortalOpening opening, PortalShape shape, PortalEdge edge);

    Optional<PortalPairInfo> find(UUID endpoint);

    List<PortalPairInfo> all();

    /** Pairs with an endpoint whose anchor opening is within {@code radius} blocks of {@code point}. */
    List<PortalPairInfo> near(ResourceKey<Level> dimension, Vec3 point, double radius);

    /** The endpoint the player is looking at within block reach, at its live placement. */
    Optional<UUID> aimedAt(ServerPlayer player);

    /** Removes the pair or mirror that owns the endpoint, or the volume portal with this ID. False if there was none. */
    boolean remove(UUID endpoint);

    PortalPairInfo setShape(UUID endpoint, PortalShape shape);

    PortalPairInfo setEdge(UUID endpoint, PortalEdge edge);

    /**
     * Re-anchors one endpoint at another opening, in any dimension, and gives it a new placement. This is an
     * instant jump. Use {@link #animate} for smooth movement within {@link PortalPlacement#MAX_OFFSET} blocks.
     */
    PortalPairInfo move(UUID endpoint, PortalOpening opening, PortalPlacement placement);

    default PortalPairInfo move(UUID endpoint, PortalOpening opening) {
        return move(endpoint, opening, PortalPlacement.IDENTITY);
    }

    /** Re-anchor this entrance to a block face. The pair becomes view-only. A face needs a nonempty
     * outline mask to draw. Moving this endpoint to an ordinary opening detaches it. */
    PortalPairInfo attachFace(UUID endpoint, ResourceKey<Level> dimension, BlockPos position, net.minecraft.core.Direction face);

    /** Sets a fixed placement immediately, stopping any animation. */
    default PortalPairInfo place(UUID endpoint, PortalPlacement placement) {
        return setMotion(endpoint, PortalMotion.hold(placement));
    }

    /**
     * Moves from the current live placement to {@code target} over {@code ticks}. The view through the other end
     * follows the moving endpoint like a camera, and travel uses the live pose.
     */
    default PortalPairInfo animate(UUID endpoint, PortalPlacement target, int ticks, PortalEasing easing, PortalRepeat repeat) {
        return setMotion(endpoint, new PortalMotion(placement(endpoint), target, gameTime(), ticks, easing, repeat));
    }

    default PortalPairInfo animate(UUID endpoint, PortalPlacement target, int ticks) {
        return animate(endpoint, target, ticks, PortalEasing.EASE_IN_OUT, PortalRepeat.ONCE);
    }

    /** Replaces the endpoint's motion. Use {@link #gameTime()} as the base for {@link PortalMotion#startTick()}. */
    PortalPairInfo setMotion(UUID endpoint, PortalMotion motion);

    /** The endpoint's placement at the current game time. */
    PortalPlacement placement(UUID endpoint);

    /** The game time motions are measured in. */
    long gameTime();

    /**
     * Makes a volume portal. From outside its box, players see the destination wherever the volume's surface covers
     * the screen, starting at that surface, as if the blocks were a window cut to their shape. Inside the box, as in
     * a hollow house, the view starts at the eye: the walls show the destination as if the player stood there. The
     * destination box is the source box turned by {@code rotation}, with its minimum corner at {@code targetOrigin}.
     * Players do not travel through volumes.
     *
     * @param live re-read the volume's blocks from the world once a second: every block in the box that is not air
     */
    PortalVolumeInfo volume(PortalVolume volume, ResourceKey<Level> targetDimension, BlockPos targetOrigin,
                            Rotation rotation, boolean live);

    default PortalVolumeInfo volume(PortalVolume volume, ResourceKey<Level> targetDimension, BlockPos targetOrigin) {
        return volume(volume, targetDimension, targetOrigin, Rotation.NONE, false);
    }

    Optional<PortalVolumeInfo> findVolume(UUID volume);

    List<PortalVolumeInfo> volumes();

    /** Volumes whose box is within {@code radius} blocks of {@code point}, nearest first. */
    List<PortalVolumeInfo> volumesNear(ResourceKey<Level> dimension, Vec3 point, double radius);

    /** Replaces the volume's cells and box, which may move to another place or dimension. */
    PortalVolumeInfo reshape(UUID volume, PortalVolume cells);

    /** Points the volume at another destination box. */
    PortalVolumeInfo retarget(UUID volume, ResourceKey<Level> targetDimension, BlockPos targetOrigin, Rotation rotation);

    /** Turns re-reading the volume's blocks from the world on or off. */
    PortalVolumeInfo setLive(UUID volume, boolean live);
}
