package art.arcane.portalforgeqa;

import art.arcane.portalforge.api.*;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.util.FakePlayer;
import java.util.List;
import java.util.UUID;

/** One real observing client and a server-driven second builder, using vanilla tracking packets. */
final class WorkshopObserver {
    private static FakePlayer holder;
    private static UUID object;
    static void run(ServerPlayer observer,String phase) {
        var api=OpticsPortalsApi.portals(observer.server);
        if (phase.equals("start")) {
            holder=new FakePlayer(observer.serverLevel(),new GameProfile(UUID.randomUUID(),"WorkshopBuilder")) {
                @Override public boolean isCreative() { return true; }
            };
            var pos=new BlockPos(13,101,17);
            var shape=new PortalBlueprint(PortalVolume.box(observer.level().dimension(),pos,pos.offset(2,2,0)),PortalBlueprint.Shape.CUBIC,Direction.SOUTH);
            object=api.createAuthored("Observer test",AuthoredPortal.Kind.MIRROR,shape,false,PortalEdge.PLAIN).id();
            holder.moveTo(12,101,21,180,0);
            holder.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(net.minecraftforge.registries.ForgeRegistries.ITEMS.getValue(
                new net.minecraft.resources.ResourceLocation("optics_portals:portal_wand"))));
            observer.connection.send(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(holder)));
            observer.connection.send(new ClientboundAddPlayerPacket(holder));
            api.pickUpAuthored(holder,object);
        } else if (phase.equals("move")) {
            holder.moveTo(18,101,21,160,8);
            observer.connection.send(new ClientboundTeleportEntityPacket(holder));
            holder.tickCount=1;
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new net.minecraftforge.event.TickEvent.PlayerTickEvent(
                net.minecraftforge.event.TickEvent.Phase.END,holder));
        } else {
            if (!api.placeHeld(holder)) throw new AssertionError("Remote grab lost");
            observer.connection.send(new ClientboundRemoveEntitiesPacket(holder.getId()));
            observer.connection.send(new ClientboundPlayerInfoRemovePacket(List.of(holder.getUUID())));
            holder=null;
        }
        System.out.println("OPTICS_QA_OBSERVER "+phase+" "+api.findAuthored(object).orElseThrow().pose().center());
    }
}
