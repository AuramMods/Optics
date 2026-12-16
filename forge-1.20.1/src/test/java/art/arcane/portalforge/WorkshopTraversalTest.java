package art.arcane.portalforge;

import art.arcane.portalforge.api.AuthoredPortal;
import art.arcane.portalforge.api.PortalBlueprint;
import art.arcane.portalforge.api.PortalEdge;
import art.arcane.portalforge.api.PortalMount;
import art.arcane.portalforge.api.PortalVolume;
import art.arcane.portalforge.api.WorkshopPose;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class WorkshopTraversalTest {
    private static final AuthoredPortal POCKET = doorway("mini_scaled:pockets", new BlockPos(512, 64, 0),
        new BlockPos(515, 67, 0), Direction.SOUTH);
    private static final AuthoredPortal WORLD = doorway("minecraft:overworld", new BlockPos(-584, 113, 422),
        new BlockPos(-584, 114, 423), Direction.WEST);

    private static AuthoredPortal doorway(String dimension, BlockPos from, BlockPos to, Direction front) {
        var blueprint = new PortalBlueprint(PortalVolume.box(levelKey(dimension), from, to), PortalBlueprint.Shape.CUBIC, front);
        return new AuthoredPortal(UUID.randomUUID(), "Door", AuthoredPortal.Kind.PORTAL, blueprint, true,
            PortalEdge.PLAIN, null, null, 1, WorkshopPose.atMarkers(blueprint));
    }

    @SuppressWarnings("unchecked")
    private static ResourceKey<Level> levelKey(String dimension) {
        try {
            var constructor = ResourceKey.class.getDeclaredConstructor(ResourceLocation.class, ResourceLocation.class);
            constructor.setAccessible(true);
            return constructor.newInstance(ResourceLocation.tryParse("minecraft:dimension"), ResourceLocation.tryParse(dimension));
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static Vec3 cross(AuthoredPortal entry, AuthoredPortal exit, Vec3 feet, boolean front) {
        var from = WorkshopView.endpoint(entry);
        var to = WorkshopView.endpoint(exit);
        var source = PortalPose.of(from, 0);
        var target = PortalPose.of(to, 0);
        var travel = PortalPose.link(from, source, to, target, front);
        var mapped = travel.point(feet.x, feet.y + 0.9, feet.z);
        var normal = new Vec3(target.normal.x, target.normal.y, target.normal.z);
        var center = WorkshopTraversal.fitPlanarExit(entry, exit, source, target,
            new Vec3(mapped.x, mapped.y, mapped.z), normal, 0.3, 0.9);
        return center == null ? null : center.subtract(0, 0.9, 0);
    }

    @Test
    void floorLevelTravelWorksInBothDirectionsAndFromEitherSide() {
        for (boolean front : new boolean[]{true, false}) {
            var pocketFeet = new Vec3(514, 64, 0.5);
            var worldFeet = cross(POCKET, WORLD, pocketFeet, front);
            assertNotNull(worldFeet);
            assertEquals(0, worldFeet.distanceTo(new Vec3(-583.5, 113, 423)), 1e-7);
            assertEquals(0, cross(WORLD, POCKET, worldFeet, !front).distanceTo(pocketFeet), 1e-7);
        }
    }

    @Test
    void flippingEitherEndReversesTheLinkedViewAndTravelWithoutRelinking() throws IOException {
        var entrance = WORLD.withPeer(POCKET.id());
        var exit = POCKET.withPeer(WORLD.id());
        var flipped = entrance.flipped();
        assertEquals(Direction.EAST, flipped.blueprint().front());
        assertEquals(entrance.revision() + 1, flipped.revision());
        assertSame(entrance.pose(), flipped.pose());
        assertEquals(exit.id(), flipped.peer());
        assertEquals(exit.peer(), flipped.id());
        var saved = new ByteArrayOutputStream();
        NbtIo.writeCompressed(WorkshopCodec.save(flipped), saved);
        var loaded = NbtIo.readCompressed(new ByteArrayInputStream(saved.toByteArray()));
        assertEquals(Direction.EAST, Direction.byName(loaded.getString("front")));
        assertEquals(exit.id(), loaded.getUUID("peer"));
        assertEquals(flipped.revision(), loaded.getLong("revision"));
        var restored = flipped.flipped();
        assertEquals(entrance.blueprint(), restored.blueprint());
        for (boolean front : new boolean[]{true, false}) {
            var forward = link(entrance, exit, front).direction(1, 0, 0);
            var reverse = link(exit, entrance, front).direction(0, 0, -1);
            assertEquals(-1, forward.dot(link(flipped, exit, !front).direction(1, 0, 0)), 1e-7);
            assertEquals(-1, reverse.dot(link(exit, flipped, front).direction(0, 0, -1)), 1e-7);
            assertEquals(1, forward.dot(link(restored, exit, front).direction(1, 0, 0)), 1e-7);
        }
    }

    private static PortalPose.Link link(AuthoredPortal entry, AuthoredPortal exit, boolean front) {
        var source = WorkshopView.endpoint(entry);
        var target = WorkshopView.endpoint(exit);
        return PortalPose.link(source, PortalPose.of(source, 0), target, PortalPose.of(target, 0), front);
    }

    @Test
    void everyLocalAxisReversesWithoutMovingTheOpening() {
        for (var front : Direction.values()) {
            var blueprint = new PortalBlueprint(WORLD.blueprint().markers(), PortalBlueprint.Shape.VOLUMETRIC, front);
            var pose = WorkshopPose.of(WORLD.pose().dimension(), WORLD.pose().center(),
                new org.joml.Quaterniond().rotationYXZ(0.4, 0.2, -0.3));
            var portal = new AuthoredPortal(WORLD.id(), "Rotated", AuthoredPortal.Kind.PORTAL, blueprint,
                true, PortalEdge.PLAIN, POCKET.id(), null, 1, pose);
            var before = PortalPose.of(WorkshopView.endpoint(portal), 0);
            var after = PortalPose.of(WorkshopView.endpoint(portal.flipped()), 0);
            assertEquals(before.center, after.center);
            assertEquals(-1, before.normal.dot(after.normal), 1e-7, front.name());
        }
    }

    @Test
    void flippingKeepsTheMountedShapeAndOnlyReversesItsLocalFront() {
        var markers = WORLD.blueprint().markers();
        var mount = new PortalMount(UUID.randomUUID(), markers.origin());
        for (var shape : PortalBlueprint.Shape.values()) {
            var blueprint = new PortalBlueprint(markers, shape, Direction.WEST);
            var portal = new AuthoredPortal(WORLD.id(), "Mounted", AuthoredPortal.Kind.PORTAL, blueprint,
                false, PortalEdge.WISPY, POCKET.id(), null, 7, WorkshopPose.atMarkers(blueprint), mount);
            var surface = shape == PortalBlueprint.Shape.SMOOTH_VOLUMETRIC ? blueprint.smoothSurface() : null;
            var flipped = portal.flipped();
            assertEquals(new AuthoredPortal(portal.id(), portal.name(), portal.kind(), new PortalBlueprint(markers, shape, Direction.EAST),
                false, PortalEdge.WISPY, portal.peer(), null, 8, portal.pose(), mount), flipped);
            assertSame(markers, flipped.blueprint().markers());
            assertSame(blueprint.ellipsoid(), flipped.blueprint().ellipsoid());
            if (surface != null) assertSame(surface, flipped.blueprint().smoothSurface());
        }
        for (var kind : new AuthoredPortal.Kind[]{AuthoredPortal.Kind.MIRROR, AuthoredPortal.Kind.VIEWER}) {
            var other = new AuthoredPortal(WORLD.id(), "Other", kind, WORLD.blueprint(), false, PortalEdge.PLAIN,
                null, null, 1, WORLD.pose());
            assertThrows(IllegalArgumentException.class, other::flipped);
        }
    }

    @Test
    void stillRejectsInsufficientWidthAndHeight() {
        assertNull(cross(POCKET, WORLD, new Vec3(515, 64, 0.5), true));
        var low = doorway("minecraft:overworld", new BlockPos(1, 70, 0), new BlockPos(2, 70, 0), Direction.SOUTH);
        assertNull(cross(POCKET, low, new Vec3(514, 64, 0.5), true));
    }
}
