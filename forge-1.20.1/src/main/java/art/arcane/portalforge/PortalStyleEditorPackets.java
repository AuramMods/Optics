package art.arcane.portalforge;

import art.arcane.portalforge.api.OpticsPortalsApi;
import art.arcane.portalforge.api.PortalRenderStyle;
import art.arcane.portalforge.api.PortalStyleState;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import java.util.Optional;
import java.util.UUID;

/** Opening and applying a style are server operations. Preview and field drafts stay on the editing client. */
final class PortalStyleEditorPackets {
    enum Status { OPEN, SAVED, CONFLICT, UNAVAILABLE }

    static void register() {
        var channel = PortalStyleFeed.CHANNEL;
        channel.messageBuilder(Reply.class, 1, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(Reply::write).decoder(Reply::read)
            .consumerMainThread((reply, ctx) -> {
                PortalStyleScreen.receive(reply);
                ctx.get().setPacketHandled(true);
            }).add();
        PortalViews.HOST_VIEWS.messageBuilder(Attach.class, 2, NetworkDirection.PLAY_TO_SERVER)
            .encoder(Attach::write).decoder(Attach::read)
            .consumerMainThread((attach, ctx) -> {
                var player = ctx.get().getSender();
                if (player != null) attach.edit.run(player, attach);
                ctx.get().setPacketHandled(true);
            }).add();
        channel.messageBuilder(Apply.class, 2, NetworkDirection.PLAY_TO_SERVER)
            .encoder(Apply::write).decoder(Apply::read)
            .consumerMainThread((apply, ctx) -> {
                var player = ctx.get().getSender();
                if (player != null) apply.run(player);
                ctx.get().setPacketHandled(true);
            }).add();
    }

    static void open(ServerPlayer player, UUID id) {
        if (!player.hasPermissions(2)) throw new IllegalArgumentException("Operator permission required.");
        if (!PortalStyleFeed.CHANNEL.isRemotePresent(player.connection.connection))
            throw new IllegalArgumentException("This client does not support the portal style editor.");
        var api = OpticsPortalsApi.portals(player.server);
        var state = id == null ? api.defaultRenderStyle() : api.renderStyle(id);
        send(player, new Reply(UUID.randomUUID(), id, Status.OPEN, state, api.defaultRenderStyle()));
    }

    private static void send(ServerPlayer player, Reply reply) {
        PortalStyleFeed.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), reply);
    }

    private static void writeTarget(FriendlyByteBuf buf, UUID id) {
        buf.writeNullable(id, FriendlyByteBuf::writeUUID);
    }

    record Apply(UUID editor, UUID target, long expected, long expectedDefault, PortalRenderStyle style) {
        void write(FriendlyByteBuf buf) {
            buf.writeUUID(editor);
            writeTarget(buf, target);
            buf.writeVarLong(expected);
            buf.writeVarLong(expectedDefault);
            buf.writeNbt(style == null ? null : PortalStyleCodec.write(style));
        }

        static Apply read(FriendlyByteBuf buf) {
            var editor = buf.readUUID();
            var target = buf.readNullable(FriendlyByteBuf::readUUID);
            long revision = buf.readVarLong();
            long defaultRevision = buf.readVarLong();
            var data = buf.readNbt();
            return new Apply(editor, target, revision, defaultRevision, data == null ? null : PortalStyleCodec.read(data));
        }

        void run(ServerPlayer player) { run(player, null); }

        void run(ServerPlayer player, Attach attach) {
            var api = OpticsPortalsApi.portals(player.server);
            if (!player.hasPermissions(2) || (target != null && api.find(target).isEmpty() && api.findVolume(target).isEmpty() && api.findAuthored(target).isEmpty())) {
                send(player, new Reply(editor, target, Status.UNAVAILABLE, null, null));
                return;
            }
            var defaults = api.defaultRenderStyle();
            var current = target == null ? defaults : api.renderStyle(target);
            // The preview of an inherited reset also depends on the server default.
            if (current.baseRevision() != expected || (target != null && style == null && defaults.baseRevision() != expectedDefault)) {
                send(player, new Reply(editor, target, Status.CONFLICT, current, defaults));
                return;
            }
            if (attach != null) {
                var pair = PortalStore.get(player.server).find(target);
                var level = player.serverLevel();
                if (pair == null || !pair.end(target).save().equals(attach.expectedEnd)
                    || !level.dimension().location().equals(attach.dimension)
                    || !level.hasChunkAt(attach.position) || !level.isInWorldBounds(attach.position)
                    || !net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(level.getBlockState(attach.position).getBlock()).equals(attach.block)) {
                    send(player, new Reply(editor, target, Status.CONFLICT, current, defaults));
                    return;
                }
                try {
                    api.attachFace(target, level.dimension(), attach.position, attach.face);
                } catch (IllegalArgumentException failure) {
                    player.sendSystemMessage(net.minecraft.network.chat.Component.literal(failure.getMessage()));
                    send(player, new Reply(editor, target, Status.CONFLICT, current, defaults));
                    return;
                }
            }
            PortalStyleState result;
            if (target == null) result = api.setDefaultRenderStyle(style == null ? PortalRenderStyle.ADAPTIVE : style);
            else result = style == null ? api.resetRenderStyle(target) : api.setRenderStyle(target, style);
            send(player, new Reply(editor, target, Status.SAVED, result, api.defaultRenderStyle()));
        }
    }

    record Attach(Apply edit, net.minecraft.nbt.CompoundTag expectedEnd, net.minecraft.resources.ResourceLocation dimension,
                  net.minecraft.core.BlockPos position, net.minecraft.core.Direction face, net.minecraft.resources.ResourceLocation block) {
        void write(FriendlyByteBuf buf) {
            edit.write(buf);
            buf.writeNbt(expectedEnd);
            buf.writeResourceLocation(dimension).writeBlockPos(position).writeEnum(face).writeResourceLocation(block);
        }
        static Attach read(FriendlyByteBuf buf) {
            return new Attach(Apply.read(buf), buf.readNbt(), buf.readResourceLocation(), buf.readBlockPos(),
                buf.readEnum(net.minecraft.core.Direction.class), buf.readResourceLocation());
        }
    }

    record Reply(UUID editor, UUID target, Status status, PortalStyleState state, PortalStyleState defaults) {
        void write(FriendlyByteBuf buf) {
            buf.writeUUID(editor);
            writeTarget(buf, target);
            buf.writeEnum(status);
            if (status == Status.UNAVAILABLE) return;
            buf.writeNbt(PortalStyleCodec.write(state.style()));
            buf.writeBoolean(state.inherited());
            buf.writeVarLong(state.baseRevision());
            buf.writeVarLong(state.signalRevision());
            buf.writeNbt(state.instability().map(PortalStyleCodec::writeSignal).orElse(null));
            buf.writeVarLong(defaults.baseRevision());
            buf.writeNbt(PortalStyleCodec.write(defaults.style()));
        }

        static Reply read(FriendlyByteBuf buf) {
            var editor = buf.readUUID();
            var id = buf.readNullable(FriendlyByteBuf::readUUID);
            var status = buf.readEnum(Status.class);
            if (status == Status.UNAVAILABLE) return new Reply(editor, id, status, null, null);
            var style = PortalStyleCodec.read(buf.readNbt());
            boolean inherited = buf.readBoolean();
            long base = buf.readVarLong(), signal = buf.readVarLong();
            var ramp = Optional.ofNullable(buf.readNbt()).map(PortalStyleCodec::readSignal);
            long defaultRevision = buf.readVarLong();
            var defaults = new PortalStyleState(PortalStyleCodec.read(buf.readNbt()), false, defaultRevision, Optional.empty(), 0);
            return new Reply(editor, id, status, new PortalStyleState(style, inherited, base, ramp, signal), defaults);
        }
    }
}
