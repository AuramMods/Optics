package art.arcane.portalforge;

import art.arcane.optics.stream.Brick;
import art.arcane.optics.stream.ViewStreamLimits;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class PortalSectionTest {
    @Test void reuseRequiresTheEntireHaloIncludingLightingAndExtras() {
        var dimension = ResourceLocation.tryParse("minecraft:overworld");
        var center = new PortalSection.Key(dimension, 1);
        var corner = new PortalSection.Key(dimension, 2);
        var previous = new PortalSection[27];
        previous[13] = new PortalSection(center, 1, Brick.single(0, 2));
        var incoming = previous.clone();
        incoming[13] = new PortalSection(center, 2, Brick.single(0, 2));
        assertTrue(PortalSection.sameInputs(previous, incoming));
        incoming[26] = new PortalSection(corner, 1, Brick.empty(0));
        assertFalse(PortalSection.sameInputs(previous, incoming));
        previous[26] = incoming[26];
        var stone = Brick.single(0, 1);
        incoming[26] = new PortalSection(corner, 2, stone);
        assertFalse(PortalSection.sameInputs(previous, incoming));
        var dark = new byte[ViewStreamLimits.LIGHT_NIBBLE_BYTES];
        var lit = dark.clone();
        lit[0] = 15;
        previous[26] = new PortalSection(corner, 2, stone.withLight(dark, dark));
        incoming[26] = new PortalSection(corner, 2, stone.withLight(lit, dark));
        assertFalse(PortalSection.sameInputs(previous, incoming));
        incoming[26] = new PortalSection(corner, 2, previous[26].brick().withBlockEntities(
            new Brick.BlockEntityCell[]{new Brick.BlockEntityCell(0, new byte[]{1})}));
        assertFalse(PortalSection.sameInputs(previous, incoming));
        incoming[26] = new PortalSection(center, 2, previous[26].brick());
        assertFalse(PortalSection.sameInputs(previous, incoming));
        incoming[26] = null;
        assertFalse(PortalSection.sameInputs(previous, incoming));
    }
}
