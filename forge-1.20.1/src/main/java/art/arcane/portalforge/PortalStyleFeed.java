package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalInstability;
import art.arcane.portalforge.api.PortalRenderStyle;
import art.arcane.portalforge.api.PortalStyleState;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Style traffic is scoped to the directed views offered to this player, including graph children. */
final class PortalStyleFeed {
    private static final int BATCH = 32;
    private static final String VERSION = "1";
    static final net.minecraftforge.network.simple.SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder
        .named(ResourceLocation.tryParse(OpticsPortals.ID + ":render_style"))
        .networkProtocolVersion(() -> VERSION)
        .clientAcceptedVersions(NetworkRegistry.acceptMissingOr(VERSION))
        .serverAcceptedVersions(NetworkRegistry.acceptMissingOr(VERSION)).simpleChannel();
    static final PortalStyleState DEFAULT = new PortalStyleState(PortalRenderStyle.ADAPTIVE, true, 0, Optional.empty(), 0);

    private final Map<ServerPlayer, Map<UUID, PortalStyleState>> sent = new IdentityHashMap<>();
    private long sequence;

    PortalStyleFeed() {
        CHANNEL.messageBuilder(Batch.class, 0, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(Batch::write).decoder(Batch::read)
            .consumerMainThread((batch, ctx) -> {
                ClientPortalViews.applyStyles(batch);
                ctx.get().setPacketHandled(true);
            }).add();
        PortalStyleEditorPackets.register();
    }

    void refresh(ServerPlayer player, PortalStore store, List<PortalViews.Root> roots, List<PortalViews.Root> watched) {
        if (!CHANNEL.isRemotePresent(player.connection.connection)) return;
        var previous = sent.get(player);
        boolean reset = previous == null;
        var next = new HashMap<UUID, PortalStyleState>();
        for (var root : roots) collect(store, root, next);
        for (var child : watched) collect(store, child, next);
        if (next.equals(previous)) return;
        var changes = new ArrayList<Delta>();
        if (previous != null) for (var id : previous.keySet()) {
            if (!next.containsKey(id)) changes.add(new Delta(id, 0, DEFAULT));
        }
        for (var entry : next.entrySet()) {
            var state = entry.getValue();
            var old = reset ? null : previous.get(entry.getKey());
            int flags = 0;
            if (old == null || old.baseRevision() != state.baseRevision()) flags |= 1;
            if (old == null || old.signalRevision() != state.signalRevision()) flags |= 2;
            if (flags != 0) changes.add(new Delta(entry.getKey(), flags, state));
        }
        if (reset && changes.isEmpty()) send(player, true, List.of());
        for (int i = 0; i < changes.size(); i += BATCH)
            send(player, reset && i == 0, List.copyOf(changes.subList(i, Math.min(i + BATCH, changes.size()))));
        sent.put(player, next);
    }

    private static void collect(PortalStore store, PortalViews.Root view, Map<UUID, PortalStyleState> next) {
        var id = view.source().id();
        var state = store.styles.get(id);
        if (!state.equals(DEFAULT)) next.put(id, state);
    }

    private void send(ServerPlayer player, boolean reset, List<Delta> changes) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new Batch(++sequence, reset, changes));
    }

    void forget(ServerPlayer player) { sent.remove(player); }
    void clear() { sent.clear(); }

    record Delta(UUID id, int flags, PortalStyleState state) {
        PortalStyleState apply(PortalStyleState previous) {
            boolean base = (flags & 1) != 0;
            boolean live = (flags & 2) != 0;
            return new PortalStyleState(base ? state.style() : previous.style(), base ? state.inherited() : previous.inherited(),
                base ? state.baseRevision() : previous.baseRevision(), live ? state.instability() : previous.instability(),
                live ? state.signalRevision() : previous.signalRevision());
        }
    }

    record Batch(long sequence, boolean reset, List<Delta> changes) {
        void write(FriendlyByteBuf out) {
            out.writeVarLong(sequence).writeBoolean(reset);
            out.writeVarInt(changes.size());
            for (var change : changes) {
                out.writeUUID(change.id()).writeByte(change.flags());
                var state = change.state();
                if ((change.flags() & 1) != 0) {
                    out.writeVarLong(state.baseRevision()).writeBoolean(state.inherited());
                    out.writeNbt(PortalStyleCodec.write(state.style()));
                }
                if ((change.flags() & 2) != 0) {
                    out.writeVarLong(state.signalRevision());
                    out.writeNbt(state.instability().map(PortalStyleCodec::writeSignal).orElse(null));
                }
            }
        }

        static Batch read(FriendlyByteBuf in) {
            long sequence = in.readVarLong();
            boolean reset = in.readBoolean();
            int size = in.readVarInt();
            if (size < 0 || size > BATCH) throw new IllegalArgumentException("Invalid portal style batch size.");
            var changes = new ArrayList<Delta>(size);
            for (int i = 0; i < size; i++) {
                var id = in.readUUID();
                int flags = in.readUnsignedByte();
                if (flags > 3) throw new IllegalArgumentException("Invalid portal style flags.");
                var style = PortalRenderStyle.ADAPTIVE;
                long base = 0, signal = 0;
                boolean inherited = true;
                Optional<PortalInstability> instability = Optional.empty();
                if ((flags & 1) != 0) {
                    base = in.readVarLong();
                    inherited = in.readBoolean();
                    style = PortalStyleCodec.read(java.util.Objects.requireNonNull(in.readNbt()));
                }
                if ((flags & 2) != 0) {
                    signal = in.readVarLong();
                    instability = Optional.ofNullable(in.readNbt()).map(PortalStyleCodec::readSignal);
                }
                changes.add(new Delta(id, flags, new PortalStyleState(style, inherited, base, instability, signal)));
            }
            return new Batch(sequence, reset, changes);
        }
    }
}
