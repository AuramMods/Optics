package art.arcane.portalforge;

import art.arcane.portalforge.api.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.PacketDistributor;
import org.joml.Quaterniond;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** One grab frame per holder. Terrain stays put and the last absolute pose is saved with the portal. */
final class WorkshopCarry {
    record Grip(UUID holder,UUID portal,InteractionHand hand,int slot,net.minecraft.core.Direction front,WorkshopPose relative) {
        WorkshopPose at(Player player, float partial) {
            var eye = eye(player,partial);
            return WorkshopPose.of(player.level().dimension(),eye.center().add(eye.worldVector(relative.center())),
                eye.rotation().mul(relative.rotation()));
        }
    }
    record Notice(UUID holder, Grip grip, WorkshopPose placed) {
        Notice(UUID holder,Grip grip) { this(holder,grip,null); }
    }
    record Input(boolean place,int steps) {}

    private final Map<UUID,Grip> grips = new HashMap<>();

    static WorkshopPose eye(Player p,float partial) {
        var rotation = new Quaterniond().rotationYXZ(-Math.toRadians(p.getViewYRot(partial)), Math.toRadians(p.getViewXRot(partial)),0);
        return WorkshopPose.of(p.level().dimension(),p.getEyePosition(partial),rotation);
    }

    void pickUp(ServerPlayer p, AuthoredPortal portal) {
        if (grips.values().stream().anyMatch(g -> g.portal.equals(portal.id())))
            throw new IllegalArgumentException("This portal is already being held.");
        if (grips.containsKey(p.getUUID())) throw new IllegalArgumentException("Place the held portal first.");
        var eye = eye(p,1);
        var pose = portal.pose();
        var relative = WorkshopPose.of(eye.dimension(),eye.localVector(pose.center().subtract(eye.center())),
            eye.rotation().conjugate().mul(pose.rotation()));
        var hand = p.getMainHandItem().is(OpticsPortals.WAND.get()) ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        var grip = new Grip(p.getUUID(),portal.id(),hand,p.getInventory().selected,portal.blueprint().front(),relative);
        grips.put(p.getUUID(),grip);
        publish(p,grip);
        p.displayClientMessage(Component.literal("Scroll to adjust reach · Click to place " + portal.name()), true);
    }

    static void publish(ServerPlayer p,Grip grip) {
        broadcast(p,new Notice(p.getUUID(),grip));
    }

    void updateFront(MinecraftServer server, AuthoredPortal portal) {
        for (var entry : grips.entrySet()) {
            var grip = entry.getValue();
            if (!grip.portal.equals(portal.id())) continue;
            var next = new Grip(grip.holder, grip.portal, grip.hand, grip.slot, portal.blueprint().front(), grip.relative);
            entry.setValue(next);
            var holder = server.getPlayerList().getPlayer(grip.holder);
            if (holder != null) publish(holder, next);
            return;
        }
    }

    private static void broadcast(ServerPlayer p,Notice notice) {
        // Only workshop-capable observers can consume the notice.
        for (var observer : p.server.getPlayerList().getPlayers()) {
            if (observer != p && (observer.level()!=p.level() || observer.distanceToSqr(p)>192*192)) continue;
            send(observer,notice);
        }
    }

    static void send(ServerPlayer p,Notice notice) {
        if (PortalWorkshop.CHANNEL.isRemotePresent(p.connection.connection))
            PortalWorkshop.CHANNEL.send(PacketDistributor.PLAYER.with(() -> p),notice);
    }

    void observing(ServerPlayer observer,Player holder) {
        send(observer,new Notice(holder.getUUID(),grips.get(holder.getUUID())));
    }

    java.util.Optional<UUID> heldPortal(ServerPlayer p) {
        return java.util.Optional.ofNullable(grips.get(p.getUUID())).map(Grip::portal);
    }

    boolean holding(ServerPlayer p,UUID portal) {
        var g=grips.get(p.getUUID());
        return g!=null && g.portal.equals(portal);
    }

    boolean holding(UUID portal) {
        return grips.values().stream().anyMatch(grip -> grip.portal.equals(portal));
    }

    boolean place(ServerPlayer p) {
        if (!grips.containsKey(p.getUUID())) return false;
        tick(p);
        release(p);
        return true;
    }

    boolean release(ServerPlayer p) {
        var g=grips.remove(p.getUUID());
        if (g==null) return false;
        var portal = PortalStore.get(p.server).authored(g.portal);
        broadcast(p,portal == null ? new Notice(p.getUUID(),null) : new Notice(p.getUUID(),g,portal.pose()));
        return true;
    }

    void input(ServerPlayer p,Input input) {
        var g=grips.get(p.getUUID());
        if (g==null) return;
        if (input.place) {
            place(p);
        } else if (input.steps!=0) {
            var offset=g.relative.center();
            var direction=offset.lengthSqr()<1e-8 ? new Vec3(0,0,1) : offset.normalize();
            double length=Math.clamp(offset.length()+Math.clamp(input.steps,-8,8)*0.5,0.5,256);
            var next=new Grip(g.holder,g.portal,g.hand,g.slot,g.front,WorkshopPose.of(g.relative.dimension(),direction.scale(length),g.relative.rotation()));
            grips.put(p.getUUID(),next);
            publish(p,next);
            tick(p);
        }
    }

    void tick(ServerPlayer p) {
        var g=grips.get(p.getUUID());
        if (g==null) return;
        if (!p.isAlive() || !p.getItemInHand(g.hand).is(OpticsPortals.WAND.get()) || p.getInventory().selected!=g.slot
            || !PortalAuthoring.mayEdit(p.createCommandSourceStack())) { release(p); return; }
        try {
            OpticsPortalsApi.portals(p.server).placeAuthored(g.portal,g.at(p,1));
        } catch (IllegalArgumentException invalid) {
            release(p);
            p.displayClientMessage(Component.literal(invalid.getMessage()),true);
        }
    }

    void clear() { grips.clear(); }
}
