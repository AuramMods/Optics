package art.arcane.portalforge.api;

import net.minecraft.resources.ResourceLocation;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/** Independent visual cutout for a planar opening. Traversal still uses the server's PortalShape. */
public record PortalOutline(Optional<PortalRenderStyle.Grid> steps, Mask mask, Classification classification) {
    public enum Classification { EXACT, TILES }

    public PortalOutline(Optional<PortalRenderStyle.Grid> steps, Mask mask) {
        this(steps, mask, Classification.EXACT);
    }

    public static final PortalOutline SMOOTH = new PortalOutline(Optional.empty(), Full.INSTANCE);

    public PortalOutline {
        Objects.requireNonNull(steps);
        Objects.requireNonNull(mask);
        Objects.requireNonNull(classification);
    }

    public PortalOutline withSteps(int columns, int rows) {
        return new PortalOutline(Optional.of(new PortalRenderStyle.Grid(columns, rows)), mask, classification);
    }

    public PortalOutline smoothEdges() { return new PortalOutline(Optional.empty(), mask, classification); }
    public PortalOutline withMask(Mask next) { return new PortalOutline(steps, next, classification); }

    public PortalOutline withClassification(Classification next) { return new PortalOutline(steps, mask, next); }

    public sealed interface Mask permits Full, Bits, Texture, SpriteMasks {}
    public enum Full implements Mask { INSTANCE }

    /** Asset ID resolves to textures/portal_masks/&lt;path&gt;.png. Alpha of at least 128 selects the remote view. */
    public record Texture(ResourceLocation id) implements Mask {
        public Texture { Objects.requireNonNull(id); }
    }

    /** Per-sprite companion masks under a pack directory, for host models with multiple texture variants. */
    public record SpriteMasks(ResourceLocation directory) implements Mask {
        public SpriteMasks { Objects.requireNonNull(directory); }

        public Texture forSprite(ResourceLocation sprite) {
            return new Texture(directory.withSuffix("/" + sprite.getNamespace() + "/" + sprite.getPath()));
        }
    }

    /** Hex-encoded rows from top to bottom. Each row starts a new byte, with its left pixel in the high bit. */
    public record Bits(int width, int height, String hex) implements Mask {
        public Bits {
            Objects.requireNonNull(hex);
            if (width < 1 || height < 1 || width > 128 || height > 128)
                throw new IllegalArgumentException("A portal bit mask must be between 1 and 128 pixels per axis.");
            int rowBytes = (width + 7) / 8;
            if (hex.length() != 2 * rowBytes * height || !hex.matches("[0-9A-Fa-f]+"))
                throw new IllegalArgumentException("Expected " + 2 * rowBytes * height + " hexadecimal mask digits.");
            hex = hex.toLowerCase(Locale.ROOT);
        }

        public boolean contains(int x, int y) {
            if (x < 0 || x >= width || y < 0 || y >= height) return false;
            int digit = y * ((width + 7) / 8) * 2 + x / 4;
            return (Character.digit(hex.charAt(digit), 16) & (8 >> (x % 4))) != 0;
        }
    }
}
