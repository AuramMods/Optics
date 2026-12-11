package art.arcane.portalforge;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import java.util.UUID;

/** Requests describe only IDs from the server's nearby-root snapshot. No client-supplied world positions. */
final class PortalCameraDemand {
    static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder
        .named(new ResourceLocation(OpticsPortals.ID, "camera_views"))
        .networkProtocolVersion(() -> "1").clientAcceptedVersions(NetworkRegistry.acceptMissingOr("1"))
        .serverAcceptedVersions(NetworkRegistry.acceptMissingOr("1")).simpleChannel();

    record Report(ResourceLocation level, List<UUID> sources) {
        private static Report read(FriendlyByteBuf buf) {
            var level = buf.readResourceLocation();
            var ids = buf.readCollection(FriendlyByteBuf.limitValue(java.util.ArrayList::new, PortalViews.MAX_ROOTS), FriendlyByteBuf::readUUID);
            return new Report(level, ids);
        }
    }

    private record Seen(List<UUID> sources, int tick) {}
    // A shader reload or a stalled render thread can miss several one-second heartbeats.
    private static final int REPORT_TIMEOUT_TICKS = 20 * 15;
    private final Map<ServerPlayer,Seen> requests = new IdentityHashMap<>();

    PortalCameraDemand() {
        CHANNEL.messageBuilder(Report.class, 0, NetworkDirection.PLAY_TO_SERVER)
            .encoder((report,buf) -> { buf.writeResourceLocation(report.level()); buf.writeCollection(report.sources(),FriendlyByteBuf::writeUUID); })
            .decoder(Report::read).consumerMainThread((report,ctx) -> {
                var player = ctx.get().getSender();
                if (player != null && player.level().dimension().location().equals(report.level()))
                    requests.put(player,new Seen(List.copyOf(new LinkedHashSet<>(report.sources())),player.tickCount));
                ctx.get().setPacketHandled(true);
            }).add();
    }

    List<PortalViews.Root> visible(ServerPlayer player,List<PortalViews.Root> nearby) {
        var seen = requests.get(player);
        if (seen == null || player.tickCount - seen.tick() > REPORT_TIMEOUT_TICKS) return List.of();
        var byId = new java.util.HashMap<UUID, PortalViews.Root>();
        for (var root : nearby) byId.put(root.source().id(), root);
        return seen.sources().stream().map(byId::get).filter(java.util.Objects::nonNull).toList();
    }
    void forget(ServerPlayer player) { requests.remove(player); }
    void clear() { requests.clear(); }
}
