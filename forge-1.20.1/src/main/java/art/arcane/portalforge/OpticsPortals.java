package art.arcane.portalforge;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

@Mod(OpticsPortals.ID)
public final class OpticsPortals {
    public static final String ID = "optics_portals";

    private static final PortalAuthoring AUTHORING = new PortalAuthoring();
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, ID);
    static final RegistryObject<Item> WAND = ITEMS.register("portal_wand", () -> new PortalWand(AUTHORING));

    public OpticsPortals() {
        PortalViews views = new PortalViews();
        var modBus = FMLJavaModLoadingContext.get().getModEventBus();
        ITEMS.register(modBus);
        modBus.addListener((BuildCreativeModeTabContentsEvent event) -> {
            if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
                event.accept(WAND);
            }
        });
        var forgeBus = MinecraftForge.EVENT_BUS;
        forgeBus.addListener((RegisterCommandsEvent event) -> AUTHORING.register(event.getDispatcher()));
        forgeBus.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                AUTHORING.forget(player);
                views.forget(player);
            }
        });
        forgeBus.addListener((PlayerEvent.Clone event) -> {
            if (event.getOriginal() instanceof ServerPlayer original) {
                if (event.isWasDeath()) {
                    AUTHORING.forget(original);
                }
                views.forget(original);
            }
        });
        forgeBus.addListener((PlayerEvent.PlayerChangedDimensionEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                views.forget(player);
            }
        });
        forgeBus.addListener((TickEvent.PlayerTickEvent event) -> {
            if (event.phase == TickEvent.Phase.END && event.player instanceof ServerPlayer player
                && player.tickCount % 4 == 0) {
                views.refresh(player);
            }
        });
        forgeBus.addListener((TickEvent.ServerTickEvent event) -> {
            if (event.phase == TickEvent.Phase.END) {
                views.tick();
                if (event.getServer().getTickCount() % 20 == 0) PortalServiceImpl.refreshLiveVolumes(event.getServer());
            }
        });
        forgeBus.addListener((ServerStoppingEvent event) -> {
            AUTHORING.clear();
            views.clear();
        });
    }
}
