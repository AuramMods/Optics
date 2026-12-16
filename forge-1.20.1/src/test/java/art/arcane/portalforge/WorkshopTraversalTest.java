package art.arcane.portalforge;

import art.arcane.portalforge.api.AuthoredPortal;
import art.arcane.portalforge.api.PortalBlueprint;
import art.arcane.portalforge.api.PortalEdge;
import art.arcane.portalforge.api.PortalVolume;
import art.arcane.portalforge.api.WorkshopPose;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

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
    void stillRejectsInsufficientWidthAndHeight() {
        assertNull(cross(POCKET, WORLD, new Vec3(515, 64, 0.5), true));
        var low = doorway("minecraft:overworld", new BlockPos(1, 70, 0), new BlockPos(2, 70, 0), Direction.SOUTH);
        assertNull(cross(POCKET, low, new Vec3(514, 64, 0.5), true));
    }
}
