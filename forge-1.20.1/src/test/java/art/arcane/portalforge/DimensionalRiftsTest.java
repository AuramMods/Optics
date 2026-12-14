package art.arcane.portalforge;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class DimensionalRiftsTest {
    private static final DimensionalRifts.Anchor GATE = new DimensionalRifts.Anchor(
        ResourceLocation.tryParse("minecraft:overworld"), new BlockPos(-156, 64, 117));
    private static final String DUNGEON = "{type:'dimdoors:global',target:{world:'dimdoors:dungeon_pockets',pos:[I;258,6,260]}}";

    @Test
    void bothApproachesLookPastTheClosedDungeonDoor() throws Exception {
        var tag = TagParser.parseTag("{size:991.3859f,closing:0b,data:{destination:" + DUNGEON + "}}");
        var destination = DimensionalRifts.destination(GATE, tag);
        assertEquals(new DimensionalRifts.Anchor(ResourceLocation.tryParse("dimdoors:dungeon_pockets"),
            new BlockPos(258, 6, 260)), destination);
        var source = GATE.entrance(Direction.EAST, false);
        var root = new PortalViews.Root(source, destination.exit(Direction.EAST, true), false);
        assertTrue(DimensionalRifts.isView(root));
        assertFalse(root.mirror());
        var entrance = PortalPose.of(source, 0);
        for (boolean front : new boolean[]{true, false}) {
            var target = DimensionalRifts.exit(root, front);
            var link = PortalPose.link(source, entrance, target, PortalPose.of(target, 0), front);
            assertEquals(257.999, link.exit().x, 1e-6);
            assertEquals(1, link.clipNormal().x, 1e-6);
            assertEquals(-1, link.direction(front ? -1 : 1, 0, 0).x, 1e-6);
            assertEquals(7, link.point(-155.5, 65, 117.5).y, 1e-6);
        }
    }

    @Test
    void doorOffsetsAndViewIdentitySurviveTheNetwork() throws Exception {
        var destination = DimensionalRifts.destination(GATE, TagParser.parseTag("{data:{destination:" + DUNGEON + "}}"));
        var root = new PortalViews.Root(GATE.entrance(Direction.NORTH, true), destination.exit(Direction.EAST, true), false);
        for (var format : PortalViews.Format.values()) {
            if (!format.posed()) continue;
            var buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                PortalViews.Snapshot.writeLink(buffer, root, format);
                var decoded = PortalViews.Snapshot.readLink(buffer, format);
                assertEquals(root, decoded);
                assertTrue(DimensionalRifts.isView(decoded));
                assertEquals(117.81, PortalPose.of(decoded.source(), 0).center.z, 1e-6);
                assertEquals(0, buffer.readableBytes());
            } finally {
                buffer.release();
            }
        }
    }

    @Test
    void onlyFixedDestinationsBecomeViews() throws Exception {
        var expected = new DimensionalRifts.Anchor(GATE.dimension(), new BlockPos(-157, 65, 120));
        for (String link : new String[]{"{type:'dimdoors:local',target:[I;-157,65,120]}",
            "{type:'dimdoors:relative',offset:[I;-1,1,3]}",
            "{type:'dimdoors:public_pocket',wrappedDestination:{type:'dimdoors:relative',offset:[I;-1,1,3]}}"}) {
            assertEquals(expected, DimensionalRifts.destination(GATE, TagParser.parseTag("{data:{destination:" + link + "}}")));
        }
        for (String link : new String[]{"{}", "{type:'dimdoors:available_link'}", "{type:'dimdoors:template'}",
            "{type:'dimdoors:private_pocket',wrappedDestination:" + DUNGEON + "}",
            "{type:'dimdoors:local',target:[I;1,2]}", "{type:'dimdoors:global',target:{pos:[I;1,2,3]}}"}) {
            assertNull(DimensionalRifts.destination(GATE, TagParser.parseTag("{data:{destination:" + link + "}}")));
        }
        for (String flag : new String[]{"closing", "locked"}) {
            assertNull(DimensionalRifts.destination(GATE, TagParser.parseTag("{" + flag + ":1b,data:{destination:" + DUNGEON + "}}")));
        }
    }

    @Test
    void ordinaryPortalsAtTheSameBlockKeepTheirOwnOrientation() {
        var source = new PortalPair.End(UUID.randomUUID(), GATE.entrance(Direction.EAST, false).opening());
        var target = GATE.exit(Direction.NORTH, true);
        var root = new PortalViews.Root(source, target, false);
        assertFalse(DimensionalRifts.isView(root));
        assertSame(target, DimensionalRifts.exit(root, false));
        assertNotEquals(GATE.id(), new DimensionalRifts.Anchor(ResourceLocation.tryParse("minecraft:the_nether"), GATE.pos()).id());
    }
}
