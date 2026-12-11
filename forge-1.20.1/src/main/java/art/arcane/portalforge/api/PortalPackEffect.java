package art.arcane.portalforge.api;

import java.util.Objects;
import net.minecraft.resources.ResourceLocation;

/** Selects shader-pack code by resource ID. Each of its four controls is normalized to [0, 1]. */
public record PortalPackEffect(ResourceLocation id, float x, float y, float z, float w) {
    public static final PortalPackEffect NONE = new PortalPackEffect(new ResourceLocation("optics_portals", "none"), 0, 0, 0, 0);

    public PortalPackEffect {
        Objects.requireNonNull(id);
        if (id.toString().length() > 128 || !unit(x) || !unit(y) || !unit(z) || !unit(w))
            throw new IllegalArgumentException("Expected an effect ID of at most 128 characters and four controls in [0, 1].");
    }

    private static boolean unit(float value) { return value >= 0 && value <= 1; }

    /** 64-bit FNV-1a of the ASCII resource ID, delivered as four exact low-to-high 16-bit words. */
    public long shaderKey() {
        if (id.equals(NONE.id)) return 0;
        long key = 0xcbf29ce484222325L;
        String name = id.toString();
        for (int i = 0; i < name.length(); i++) key = (key ^ name.charAt(i)) * 0x100000001b3L;
        return key;
    }
}
