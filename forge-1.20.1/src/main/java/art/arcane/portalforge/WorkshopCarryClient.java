package art.arcane.portalforge;

import art.arcane.portalforge.api.WorkshopPose;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** In-world mouse input only. Sampling the tracked player's interpolated eye keeps rotation smooth between server ticks. */
@Mod.EventBusSubscriber(modid=OpticsPortals.ID,value=Dist.CLIENT)
final class WorkshopCarryClient {
    private static final Map<UUID,WorkshopCarry.Grip> grips = new HashMap<>();
    static void receive(WorkshopCarry.Notice msg) {
        grips.values().removeIf(g -> g.holder().equals(msg.holder()));
        var grip = msg.grip();
        if (grip == null) return;
        if (msg.placed() == null) grips.put(grip.portal(),grip);
        else {
            sources.remove(grip.portal());
            targets.remove(grip.portal());
            ClientPortalViews.placed(grip,msg.placed());
        }
    }
    private record Sample(WorkshopPose from,WorkshopPose to,long nanos) {}
    private static final Map<UUID,Sample> sources = new HashMap<>();
    private static final Map<UUID,Sample> targets = new HashMap<>();
    static void clear() { grips.clear(); sources.clear(); targets.clear(); }
    static void sample(PortalViews.Root old, art.arcane.portalforge.api.AuthoredPortal next, PortalPair.End target) {
        var before=old.workshop().portal().pose();
        if (!before.equals(next.pose())) {
            sources.put(next.id(),new Sample(before,next.pose(),System.nanoTime()));
        }
        if (!target.equals(old.target()) && !target.id().equals(next.id())) {
            // The synthetic target carries a composed rotation. Smooth this packet even if the holder is remote.
            var oldPose=endPose(old.target()); var newPose=endPose(target);
            targets.put(target.id(),new Sample(oldPose,newPose,System.nanoTime()));
        }
    }

    private static WorkshopPose endPose(PortalPair.End end) {
        var p=PortalPose.of(end,0);
        return WorkshopPose.of(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,end.opening().dimension()),
            new net.minecraft.world.phys.Vec3(p.center.x,p.center.y,p.center.z),p.rotation.getNormalizedRotation(new org.joml.Quaterniond()));
    }

    private static WorkshopPose interpolated(Map<UUID,Sample> samples,UUID id,WorkshopPose current) {
        var s=samples.get(id);
        if (s==null || !s.to.equals(current) || !s.from.dimension().equals(current.dimension()) || s.from.center().distanceToSqr(current.center())>64) return current;
        double t=(System.nanoTime()-s.nanos)/200_000_000.0;
        if (t>=1) { samples.remove(id); return current; }
        return WorkshopPose.of(current.dimension(),s.from.center().lerp(current.center(),t),s.from.rotation().slerp(current.rotation(),t));
    }

    static PortalViews.Root present(PortalViews.Root root) {
        if (root.workshop()==null || root.mounted()) return root;
        var p=root.workshop().portal();
        var source=live(p.id());
        if (source==null) source=interpolated(sources,p.id(),p.pose());
        var target=root.target();
        if (!target.id().equals(p.id()) && !root.inactive()) {
            var held=live(target.id());
            if (held!=null) target=endpointAt(target,grips.get(target.id()),held);
            else if (targets.containsKey(target.id())) {
                var frame=endPose(target);
                var at=interpolated(targets,target.id(),frame);
                if (at!=frame) target=WorkshopView.movedEnd(target,frame,at);
            }
        }
        if (source.equals(p.pose()) && target==root.target()) return root;
        var placed=p.placed(source);
        var from=WorkshopView.endpoint(placed);
        return WorkshopView.root(placed,from,root.target().id().equals(p.id()) ? from : target);
    }

    static PortalPair.End endpointAt(PortalPair.End end,WorkshopCarry.Grip grip,WorkshopPose pose) {
        return WorkshopView.endpoint(end.id(),pose,grip.front(),end.opening().width(),end.opening().height());
    }

    static void retain(java.util.Set<UUID> known) {
        sources.keySet().retainAll(known);
        targets.keySet().retainAll(known);
    }

    static WorkshopPose live(UUID id) {
        var g=grips.get(id);
        if (g==null) return null;
        var mc=Minecraft.getInstance();
        var p=mc.level==null ? null : mc.level.getPlayerByUUID(g.holder());
        return p==null ? null : g.at(p,mc.getFrameTime());
    }

    private static boolean carrying() {
        var mc=Minecraft.getInstance();
        if (mc.screen!=null || mc.player==null) return false;
        return grips.values().stream().anyMatch(g -> g.holder().equals(mc.player.getUUID())
            && mc.player.getInventory().selected==g.slot() && mc.player.getItemInHand(g.hand()).is(OpticsPortals.WAND.get()));
    }
    @SubscribeEvent
    public static void wheel(InputEvent.MouseScrollingEvent e) {
        if (!carrying()) return;
        e.setCanceled(true);
        PortalWorkshop.CHANNEL.sendToServer(new WorkshopCarry.Input(false,(int)Math.copySign(1,e.getScrollDelta())));
    }
    @SubscribeEvent
    public static void click(InputEvent.InteractionKeyMappingTriggered e) {
        if (!carrying() || !(e.isAttack() || e.isUseItem())) return;
        e.setCanceled(true); e.setSwingHand(false);
        PortalWorkshop.CHANNEL.sendToServer(new WorkshopCarry.Input(true,0));
    }
}
