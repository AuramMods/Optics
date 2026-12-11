package art.arcane.portalforge;

import art.arcane.portalforge.api.WorkshopPose;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** When only poses changed, retain each client's resident blueprint and send just changed transforms. */
final class WorkshopMotionFeed {
    record Change(UUID source,WorkshopPose pose,PortalPair.End target) {}
    record Batch(ResourceLocation dimension,long graphRevision,List<Change> changes) {}

    static void register() {
        PortalViews.WORKSHOP_VIEWS.messageBuilder(Batch.class,2,NetworkDirection.PLAY_TO_CLIENT)
            .encoder((batch,b) -> {
                b.writeResourceLocation(batch.dimension); b.writeVarLong(batch.graphRevision);
                b.writeVarInt(batch.changes.size());
                for (var c:batch.changes) {
                    b.writeUUID(c.source);
                    b.writeNbt(WorkshopCodec.pose(c.pose));
                    PortalViews.Snapshot.writeEnd(b,c.target,PortalViews.Format.WORKSHOP);
                }
            }).decoder(b -> {
                var dim=b.readResourceLocation();
                long revision=b.readVarLong();
                int count=b.readVarInt();
                if (count<0 || count>4096) throw new IllegalArgumentException("Invalid workshop pose count.");
                var list=new ArrayList<Change>(count);
                for (int i=0;i<count;i++)
                    list.add(new Change(b.readUUID(),WorkshopCodec.pose(b.readNbt()),PortalViews.Snapshot.readEnd(b,PortalViews.Format.WORKSHOP)));
                return new Batch(dim,revision,list);
            }).consumerMainThread((batch,ctx) -> { ClientPortalViews.motion(batch); ctx.get().setPacketHandled(true); }).add();
    }

    static boolean send(ServerPlayer player,ResourceLocation dim,long graphRevision,List<PortalViews.Root> old,List<PortalViews.Root> next) {
        if (old.size()!=next.size()) return false;
        var changes=new ArrayList<Change>();
        for (int i=0;i<old.size();i++) {
            var a=old.get(i); var b=next.get(i);
            if (a.equals(b)) continue;
            if (a.workshop()==null || b.workshop()==null || !a.target().id().equals(b.target().id())) return false;
            var p=a.workshop().portal(); var q=b.workshop().portal();
            if (!p.placed(q.pose()).equals(q)) return false;
            changes.add(new Change(q.id(),q.pose(),b.target()));
        }
        PortalViews.WORKSHOP_VIEWS.send(PacketDistributor.PLAYER.with(() -> player),new Batch(dim,graphRevision,changes));
        return true;
    }
}
