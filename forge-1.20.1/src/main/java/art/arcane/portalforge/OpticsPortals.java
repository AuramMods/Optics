package art.arcane.portalforge;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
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
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, ID);
    static final RegistryObject<Block> MARKER = BLOCKS.register("portal_block", () -> new Block(workshopBlock()));
    static final RegistryObject<Block> SUPPORT = BLOCKS.register("portal_support", () -> new Block(workshopBlock()));
    static final RegistryObject<PortalCameraBlock> CAMERA = BLOCKS.register("portal_camera",
        () -> new PortalCameraBlock(workshopBlock()));
    private static final RegistryObject<Item> MARKER_ITEM = blockItem(MARKER);
    private static final RegistryObject<Item> SUPPORT_ITEM = blockItem(SUPPORT);
    private static final RegistryObject<Item> CAMERA_ITEM = blockItem(CAMERA);
    static final RegistryObject<Item> WAND = ITEMS.register("portal_wand", () -> new PortalWand(AUTHORING));

    private static BlockBehaviour.Properties workshopBlock() {
        return BlockBehaviour.Properties.of().strength(1.5f).sound(SoundType.COPPER).noLootTable();
    }

    private static RegistryObject<Item> blockItem(RegistryObject<? extends Block> block) {
        return ITEMS.register(block.getId().getPath(), () -> new BlockItem(block.get(), new Item.Properties()));
    }

    private static PortalWorkshop workshop;
    static PortalWorkshop workshop() { return workshop; }

    private static final net.minecraftforge.common.ForgeConfigSpec.Builder CLIENT = new net.minecraftforge.common.ForgeConfigSpec.Builder();
    static final net.minecraftforge.common.ForgeConfigSpec.ConfigValue<Integer> MAX_NESTED_PROJECTIONS = CLIENT
        .comment("Additional projections visible inside a portal, mirror, or camera. Zero shows only the outer view.",
            "Set a whole number from 0 through 2147483647.")
        .define("maxNestedProjections", 7, value -> value instanceof Integer depth && depth >= 0);

    private static final net.minecraftforge.common.ForgeConfigSpec.Builder SERVER = new net.minecraftforge.common.ForgeConfigSpec.Builder();
    static final net.minecraftforge.common.ForgeConfigSpec.BooleanValue PACKING_WORKER = SERVER
        .comment("Offer changed portal sections to AuramCore's bounded worker. Disabled pending four-core benchmark results.")
        .define("portalSectionPackingWorker", false);

    public OpticsPortals() {
        net.minecraftforge.fml.ModLoadingContext.get().registerConfig(net.minecraftforge.fml.config.ModConfig.Type.SERVER, SERVER.build());
        net.minecraftforge.fml.ModLoadingContext.get().registerConfig(net.minecraftforge.fml.config.ModConfig.Type.CLIENT, CLIENT.build());
        workshop = new PortalWorkshop();
        PortalViews views = new PortalViews();
        var modBus = FMLJavaModLoadingContext.get().getModEventBus();
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        modBus.addListener(PortalActorFrames::connect);
        modBus.addListener((BuildCreativeModeTabContentsEvent event) -> {
            if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
                event.accept(WAND);
                event.accept(MARKER_ITEM);
                event.accept(SUPPORT_ITEM);
                event.accept(CAMERA_ITEM);
            }
        });
        var forgeBus = MinecraftForge.EVENT_BUS;
        if (art.arcane.portalforge.api.PortalShips.available()) VesselTraffic.register(forgeBus);
        forgeBus.addListener(net.minecraftforge.eventbus.api.EventPriority.LOWEST, ShipAnchors::moved);
        forgeBus.addListener(net.minecraftforge.eventbus.api.EventPriority.LOWEST, ShipAnchors::removed);
        views.registerSectionEvents(forgeBus);
        forgeBus.addListener((RegisterCommandsEvent event) -> AUTHORING.register(event.getDispatcher()));
        forgeBus.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                workshop.carry.release(player);
                workshop.forget(player);
                AUTHORING.forget(player);
                views.forget(player);
            }
        });
        forgeBus.addListener((PlayerEvent.Clone event) -> {
            if (event.getOriginal() instanceof ServerPlayer original) {
                if (event.isWasDeath()) {
                    workshop.carry.release(original);
                    workshop.forget(original);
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
            if (event.phase == TickEvent.Phase.END && event.player instanceof ServerPlayer player) {
                workshop.carry.tick(player);
                if (player.tickCount % 4 == 0) views.refresh(player);
            }
        });
        forgeBus.addListener((PlayerEvent.StartTracking event) -> {
            if (event.getEntity() instanceof ServerPlayer observer && event.getTarget() instanceof ServerPlayer holder)
                workshop.carry.observing(observer,holder);
        });
        forgeBus.addListener((PlayerEvent.StopTracking event) -> {
            if (event.getEntity() instanceof ServerPlayer observer && event.getTarget() instanceof ServerPlayer holder)
                WorkshopCarry.send(observer,new WorkshopCarry.Notice(holder.getUUID(),null));
        });
        forgeBus.addListener((net.minecraftforge.event.entity.living.LivingDeathEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) workshop.carry.release(player);
        });
        forgeBus.addListener((TickEvent.ServerTickEvent event) -> {
            if (event.phase == TickEvent.Phase.END) {
                ShipAnchors.maintain(event.getServer());
                PortalTraversal.tick(event.getServer());
                views.tick(!event.haveTime());
                if (event.getServer().getTickCount() % 20 == 0) PortalServiceImpl.refreshLiveVolumes(event.getServer());
            }
        });
        forgeBus.addListener((ServerStoppingEvent event) -> {
            workshop.clear();
            AUTHORING.clear();
            views.clear();
        });
    }
}
