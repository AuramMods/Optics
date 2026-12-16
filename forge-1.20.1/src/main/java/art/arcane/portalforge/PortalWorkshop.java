package art.arcane.portalforge;

import art.arcane.portalforge.api.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** The server owns each wand session, its selection and its optimistic edit revisions. */
final class PortalWorkshop {
    static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder
        .named(new ResourceLocation(OpticsPortals.ID, "workshop")).networkProtocolVersion(() -> "1")
        .clientAcceptedVersions(NetworkRegistry.acceptMissingOr("1")).serverAcceptedVersions(NetworkRegistry.acceptMissingOr("1")).simpleChannel();
    final WorkshopCarry carry = new WorkshopCarry();
    private final Map<UUID, Session> sessions = new HashMap<>();
    private record Session(UUID token, BlockPos seed, PortalBlueprint plan, AuthoredPortal editing, long styleRevision, long defaultRevision) {}
    enum Action { PREVIEW, SAVE, LINK, CAMERA, PICK_UP, CANCEL, DELETE, FLIP }
    record Request(UUID token, Action action, CompoundTag data) {}
    record Reply(UUID token, boolean open, CompoundTag data) {}

    PortalWorkshop() {
        CHANNEL.messageBuilder(WorkshopCarry.Notice.class,2,NetworkDirection.PLAY_TO_CLIENT)
            .encoder((n,b) -> {
                b.writeUUID(n.holder()); b.writeBoolean(n.grip()!=null);
                if (n.grip()!=null) {
                    var g=n.grip(); b.writeUUID(g.portal()).writeEnum(g.hand()).writeVarInt(g.slot()).writeEnum(g.front());
                    b.writeNbt(WorkshopCodec.pose(g.relative()));
                }
                b.writeNullable(n.placed(),(buf,pose) -> buf.writeNbt(WorkshopCodec.pose(pose)));
            }).decoder(b -> {
                var holder=b.readUUID();
                return new WorkshopCarry.Notice(holder,b.readBoolean() ? new WorkshopCarry.Grip(holder,b.readUUID(),
                    b.readEnum(net.minecraft.world.InteractionHand.class),b.readVarInt(),b.readEnum(Direction.class),WorkshopCodec.pose(b.readNbt())) : null,b.readNullable(buf -> WorkshopCodec.pose(buf.readNbt())));
            }).consumerMainThread((n,c) -> { WorkshopCarryClient.receive(n); c.get().setPacketHandled(true); }).add();
        CHANNEL.messageBuilder(WorkshopCarry.Input.class,3,NetworkDirection.PLAY_TO_SERVER)
            .encoder((n,b) -> { b.writeBoolean(n.place()); b.writeVarInt(n.steps()); })
            .decoder(b -> new WorkshopCarry.Input(b.readBoolean(),b.readVarInt()))
            .consumerMainThread((n,c) -> {
                var p=c.get().getSender();
                if (p!=null) carry.input(p,n);
                c.get().setPacketHandled(true);
            }).add();
        CHANNEL.messageBuilder(Request.class, 0, NetworkDirection.PLAY_TO_SERVER)
            .encoder((m,b) -> { b.writeUUID(m.token); b.writeEnum(m.action); b.writeNbt(m.data); })
            .decoder(b -> new Request(b.readUUID(), b.readEnum(Action.class), b.readNbt()))
            .consumerMainThread((m,ctx) -> {
                var p = ctx.get().getSender();
                if (p != null && m.data != null) handle(p,m);
                ctx.get().setPacketHandled(true);
            }).add();
        CHANNEL.messageBuilder(Reply.class, 1, NetworkDirection.PLAY_TO_CLIENT)
            .encoder((m,b) -> { b.writeUUID(m.token); b.writeBoolean(m.open); b.writeNbt(m.data); })
            .decoder(b -> new Reply(b.readUUID(), b.readBoolean(), b.readNbt()))
            .consumerMainThread((m,ctx) -> { WorkshopScreen.receive(m); ctx.get().setPacketHandled(true); }).add();
    }

    static void submit(Request m) { CHANNEL.sendToServer(m); }
    void forget(ServerPlayer player) { sessions.remove(player.getUUID()); }
    void clear() { sessions.clear(); carry.clear(); }

    boolean use(ServerPlayer p, BlockPos block, Direction side) {
        if (carry.place(p)) return true;
        var level = p.serverLevel();
        var store = PortalStore.get(p.server);
        var aimed = aimed(p,store);
        if (aimed != null) { open(p, null, aimed.blueprint(), aimed); return true; }
        if (block == null) return false;
        if (level.getBlockState(block).is(OpticsPortals.CAMERA.get())) {
            PortalCameraBlock.aim(p, PortalCameraBlock.viewerAt(level, block), block);
            return true;
        }
        if (!level.getBlockState(block).is(OpticsPortals.MARKER.get())) return false;
        try {
            open(p, block, select(p, block, side, PortalBlueprint.Shape.CUBIC), null);
        } catch (IllegalArgumentException e) { p.sendSystemMessage(Component.literal(e.getMessage())); }
        return true;
    }

    private static AuthoredPortal aimed(ServerPlayer p,PortalStore store) {
        var id = PortalServiceImpl.aimed(p);
        return id == null ? null : store.authored(id);
    }

    static AuthoredPortal firstHit(ServerPlayer p, PortalStore store, net.minecraft.world.phys.Vec3 eye,
                                   net.minecraft.world.phys.Vec3 end, double best) {
        AuthoredPortal aimed = null;
        var frames = ShipAnchors.server(p.server);
        for (var portal : store.authored()) {
            var bp = portal.blueprint();
            if (!portal.pose().dimension().equals(p.level().dimension())) continue;
            var live = ShipAnchors.sample(portal, frames);
            if (live == null) continue;
            var hit = BlueprintIntersection.first(bp, live.pose().localPoint(bp,eye), live.pose().localPoint(bp,end));
            if (hit != null && hit.fraction() < best) {
                aimed = portal;
                best = hit.fraction();
            }
        }
        return aimed;
    }

    private static PortalBlueprint select(ServerPlayer p, BlockPos seed, Direction face, PortalBlueprint.Shape shape) {
        return PortalBlueprint.select(p.serverLevel(), seed, face, shape, OpticsPortals.MARKER.get(), OpticsPortals.SUPPORT.get());
    }

    private void open(ServerPlayer p, BlockPos seed, PortalBlueprint plan, AuthoredPortal editing) {
        if (p.connection.connection.channel() == null || !CHANNEL.isRemotePresent(p.connection.connection)) {
            p.sendSystemMessage(Component.literal("Install the matching Optics workshop client to edit this portal."));
            return;
        }
        var api = OpticsPortalsApi.portals(p.server);
        var defaults = api.defaultRenderStyle();
        var state = editing == null ? defaults : api.renderStyle(editing.id());
        var session = new Session(UUID.randomUUID(), seed, plan, editing, state.baseRevision(), defaults.baseRevision());
        sessions.put(p.getUUID(),session);
        var data = editing == null ? WorkshopCodec.blueprint(plan) : WorkshopCodec.save(editing);
        data.put("style", PortalStyleCodec.write(state.style()));
        data.put("defaults", PortalStyleCodec.write(defaults.style()));
        data.putBoolean("inherit", editing == null || state.inherited());
        if (editing != null && editing.kind() == AuthoredPortal.Kind.PORTAL) {
            data.putBoolean("canFlip", true);
            var choices = new ListTag();
            for (var other : api.authored()) {
                if (other.id().equals(editing.id()) || other.kind() != AuthoredPortal.Kind.PORTAL) continue;
                var row = new CompoundTag();
                row.putUUID("id", other.id()); row.putString("name", other.name());
                row.putString("location", other.pose().dimension().location() + " · " + BlockPos.containing(other.pose().center()).toShortString());
                row.putLong("revision", other.revision()); choices.add(row);
            }
            data.put("choices", choices);
        }
        send(p,session,true,data);
    }

    private static void send(ServerPlayer p, Session s, boolean open, CompoundTag data) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> p), new Reply(s.token,open,data));
    }

    private void handle(ServerPlayer p, Request m) {
        var s = sessions.get(p.getUUID());
        if (s == null || !s.token.equals(m.token)) return;
        if (m.action == Action.CANCEL) { forget(p); return; }
        var api = OpticsPortalsApi.portals(p.server);
        try {
            if (!PortalAuthoring.mayEdit(p.createCommandSourceStack()) || !p.isHolding(OpticsPortals.WAND.get()))
                throw new IllegalArgumentException("Creative or operator access and a Portal Wand are required.");
            if (!(s.editing == null ? s.plan.markers().dimension() : s.editing.pose().dimension()).equals(p.level().dimension())) throw new IllegalArgumentException("Reopen the workshop in this dimension.");
            if (s.seed != null && !ShipAnchors.reachable(p, s.seed)) throw new IllegalArgumentException("Move back within reach of the selection.");
            if (s.editing != null) {
                var target = aimed(p,PortalStore.get(p.server));
                if (target == null || !target.id().equals(s.editing.id()))
                    throw new IllegalArgumentException("Aim at this portal again to edit it.");
            }
            var data = m.data;
            if (m.action == Action.PREVIEW && s.seed != null) {
                var next = select(p,s.seed,Direction.valueOf(data.getString("front")),PortalBlueprint.Shape.valueOf(data.getString("shape")));
                sessions.put(p.getUUID(),new Session(s.token,s.seed,next,null,s.styleRevision,s.defaultRevision));
                send(p,s,false,WorkshopCodec.blueprint(next));
                return;
            }
            var edited = s.editing;
            if (m.action == Action.FLIP && edited != null) {
                var next = api.flipAuthored(edited.id(), edited.revision());
                sessions.put(p.getUUID(),new Session(s.token,null,next.blueprint(),next,s.styleRevision,s.defaultRevision));
                var reply = new CompoundTag();
                reply.putBoolean("flipped",true);
                send(p,s,false,reply);
                return;
            }
            if ((m.action == Action.PICK_UP || m.action == Action.DELETE) && edited != null) {
                var current = api.findAuthored(edited.id()).orElseThrow(() -> new IllegalArgumentException("Portal removed."));
                if (current.revision() != edited.revision()) throw new IllegalArgumentException("Portal changed. Reopen the workshop.");
                if (m.action == Action.DELETE) {
                    api.remove(current.id());
                    p.displayClientMessage(Component.literal("Destroyed " + current.name()), true);
                } else api.pickUpAuthored(p,current.id());
                forget(p);
                var done = new CompoundTag(); done.putBoolean("done",true); send(p,s,false,done);
                return;
            }
            if (m.action == Action.LINK && edited != null) {
                api.linkAuthored(edited.id(), edited.revision(), data.hasUUID("id") ? data.getUUID("id") : null, data.getLong("revision"));
                openExisting(p,api,edited.id());
                return;
            }
            if (m.action == Action.CAMERA && edited != null && edited.kind() == AuthoredPortal.Kind.VIEWER) {
                if (api.findAuthored(edited.id()).isEmpty()) throw new IllegalArgumentException("Viewer removed.");
                if (!PortalCameraBlock.giveBound(p,edited.id()))
                    throw new IllegalArgumentException("Free a slot, then recover the camera again.");
                p.displayClientMessage(Component.literal("Bound camera in inventory"),true);
                return;
            }
            if (m.action != Action.SAVE) return;
            var edge = new PortalEdge(data.getFloat("amplitude"),data.getFloat("speed"));
            var style = data.contains("style") ? PortalStyleCodec.read(data.getCompound("style")) : null;
            if (style == null && api.defaultRenderStyle().baseRevision() != s.defaultRevision)
                throw new IllegalArgumentException("Default appearance changed. Reopen the workshop.");
            if (edited == null) {
                var next = select(p,s.seed,s.plan.front(),s.plan.shape());
                if (!next.markers().equals(s.plan.markers())) throw new IllegalArgumentException("The markers changed. Preview the shape again.");
                var kind = AuthoredPortal.Kind.valueOf(data.getString("kind"));
                edited = api.createAuthored(data.getString("name"),kind,next,data.getBoolean("traversal"),edge);
                if (kind == AuthoredPortal.Kind.VIEWER && !PortalCameraBlock.giveBound(p,edited.id())) {
                    api.remove(edited.id());
                    throw new IllegalArgumentException("Free a slot for the camera, then create the viewer again.");
                }
                for (var pos : next.markers().blocks()) p.serverLevel().removeBlock(pos,false);
            } else {
                if (api.renderStyle(edited.id()).baseRevision() != s.styleRevision)
                    throw new IllegalArgumentException("Appearance changed on the server. Reopen the workshop.");
                edited = api.editAuthored(edited.id(),edited.revision(),data.getString("name"),data.getBoolean("traversal"),edge);
            }
            if (style == null) api.resetRenderStyle(edited.id()); else api.setRenderStyle(edited.id(),style);
            forget(p);
            var done = new CompoundTag(); done.putBoolean("done",true); send(p,s,false,done);
            p.displayClientMessage(Component.literal("Saved " + edited.name()), true);
        } catch (IllegalArgumentException e) {
            var error = new CompoundTag(); error.putString("error",e.getMessage()); send(p,s,false,error);
        }
    }

    private void openExisting(ServerPlayer p, PortalService api, UUID id) {
        var portal = api.findAuthored(id).orElseThrow();
        open(p,null,portal.blueprint(),portal);
    }
}
