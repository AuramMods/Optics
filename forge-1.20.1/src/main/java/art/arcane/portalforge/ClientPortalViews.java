package art.arcane.portalforge;

import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Mod.EventBusSubscriber(modid = OpticsPortals.ID, value = Dist.CLIENT)
public final class ClientPortalViews {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<PortalSection.Key, PortalSection> SECTIONS = new HashMap<>();
    private static PortalViews.Snapshot snapshot;
    private static long sectionGeneration;

    private ClientPortalViews() {
    }

    static void replace(PortalViews.Snapshot next) {
        snapshot = next;
        LOGGER.debug("Received {} portal views in {}", next.roots().size(), next.dimension());
    }

    static List<PortalViews.Root> roots(ResourceLocation dimension) {
        return snapshot != null && snapshot.dimension().equals(dimension) ? snapshot.roots() : List.of();
    }

    static long sectionGeneration() {
        return sectionGeneration;
    }

    static Set<PortalSection.Key> sectionKeys() {
        return SECTIONS.keySet();
    }

    static PortalSection section(PortalSection.Key key) {
        return SECTIONS.get(key);
    }

    static void update(PortalSection next) {
        PortalSection previous = SECTIONS.get(next.key());
        if (previous == null || next.revision() > previous.revision()) {
            SECTIONS.put(next.key(), next);
            sectionGeneration++;
            LOGGER.debug("Received portal section {} revision {}", next.key(), next.revision());
        }
    }

    static void drop(PortalSection.Key key) {
        if (SECTIONS.remove(key) != null) {
            sectionGeneration++;
            LOGGER.debug("Released portal section {}", key);
        }
    }

    @SubscribeEvent
    public static void onDisconnect(ClientPlayerNetworkEvent.LoggingOut event) {
        reset();
    }

    @SubscribeEvent
    public static void onPlayerReplaced(ClientPlayerNetworkEvent.Clone event) {
        reset();
    }

    private static void reset() {
        snapshot = null;
        SECTIONS.clear();
        sectionGeneration++;
    }
}
