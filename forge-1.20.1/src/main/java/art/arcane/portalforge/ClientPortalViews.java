package art.arcane.portalforge;

import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

import java.util.List;

@Mod.EventBusSubscriber(modid = OpticsPortals.ID, value = Dist.CLIENT)
public final class ClientPortalViews {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static PortalViews.Snapshot snapshot;

    private ClientPortalViews() {
    }

    static void replace(PortalViews.Snapshot next) {
        snapshot = next;
        LOGGER.debug("Received {} portal views in {}", next.roots().size(), next.dimension());
    }

    static List<PortalViews.Root> roots(ResourceLocation dimension) {
        return snapshot != null && snapshot.dimension().equals(dimension) ? snapshot.roots() : List.of();
    }

    @SubscribeEvent
    public static void onDisconnect(ClientPlayerNetworkEvent.LoggingOut event) {
        snapshot = null;
    }
}
