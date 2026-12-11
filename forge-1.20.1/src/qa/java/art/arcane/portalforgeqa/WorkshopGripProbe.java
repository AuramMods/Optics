package art.arcane.portalforgeqa;

import art.arcane.portalforge.api.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

/** Drives the same controller and release events as both remote players on the dedicated server. */
public final class WorkshopGripProbe {
    private static void tick(ServerPlayer player) {
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new net.minecraftforge.event.TickEvent.PlayerTickEvent(
            net.minecraftforge.event.TickEvent.Phase.END,player));
    }

    public static void run(ServerPlayer first,ServerPlayer second) {
        var api = OpticsPortalsApi.portals(first.server);
        var p = new BlockPos(21,152,24);
        var shape = new PortalBlueprint(PortalVolume.box(first.level().dimension(),p,p.offset(3,2,1)),PortalBlueprint.Shape.CUBIC,Direction.SOUTH);
        var portal = api.createAuthored("Grip test",AuthoredPortal.Kind.MIRROR,shape,false,PortalEdge.PLAIN);
        first.tickCount=1;
        first.setPos(21,151,27);
        for (String action : new String[]{"right","slot","drop","death","logout"}) {
            var id = portal.id();
            first.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(net.minecraftforge.registries.ForgeRegistries.ITEMS.getValue(new net.minecraft.resources.ResourceLocation("optics_portals:portal_wand"))));
            api.pickUpAuthored(first,id);
            try {
                api.pickUpAuthored(second,id);
                throw new AssertionError("Two concurrent holders");
            } catch (IllegalArgumentException expected) { }
            first.setPos(first.position().add(1,0,1));
            tick(first);
            var placed = api.findAuthored(id).orElseThrow().pose();
            switch (action) {
                case "right" -> api.placeHeld(first);
                case "slot" -> { first.getInventory().selected = (first.getInventory().selected+1)%9; tick(first); }
                case "drop" -> { first.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY); tick(first); }
                case "death" -> net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(
                    new net.minecraftforge.event.entity.living.LivingDeathEvent(first,first.damageSources().generic()));
                case "logout" -> net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(
                    new net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent(first));
            }
            first.setPos(first.position().add(5,0,0));
            tick(first);
            if (api.heldPortal(first).isPresent() || !placed.equals(api.findAuthored(id).orElseThrow().pose()))
                throw new AssertionError("Release did not freeze the last pose: "+action);
        }
        api.remove(portal.id());
        System.out.println("OPTICS_WORKSHOP_GRIP two holders, click, slot, loss, death and disconnect passed");
    }
}
