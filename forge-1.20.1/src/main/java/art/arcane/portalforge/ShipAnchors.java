package art.arcane.portalforge;

import art.arcane.portalforge.api.AuthoredPortal;
import art.arcane.portalforge.api.PortalBlueprint;
import art.arcane.portalforge.api.PortalFrame;
import art.arcane.portalforge.api.PortalMount;
import art.arcane.portalforge.api.PortalMotion;
import art.arcane.portalforge.api.PortalPlacement;
import art.arcane.portalforge.api.PortalHostFace;
import art.arcane.portalforge.api.PortalShipMove;
import art.arcane.portalforge.api.PortalShips;
import art.arcane.portalforge.api.WorkshopPose;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

final class ShipAnchors {
    interface Frames {
        PortalFrame resolve(ResourceLocation dimension, UUID id);
    }

    private record Host(ResourceLocation dimension, UUID id) {}

    static Frames server(MinecraftServer server) {
        Map<Host, PortalFrame> frames = new HashMap<>();
        return (dimension, id) -> frames.computeIfAbsent(new Host(dimension, id), host -> {
            var level = server.getLevel(ResourceKey.create(Registries.DIMENSION, dimension));
            var ship = level == null ? null : PortalShips.get(level, id);
            return ship == null ? null : ship.current();
        });
    }

    static PortalPair.End sample(PortalPair.End end, Frames frames) {
        var opening = end.opening();
        if (opening.mount() == null) return end;
        var frame = frames.resolve(opening.dimension(), opening.mount().vessel());
        return frame == null ? null : new PortalPair.End(end.id(), opening, end.motion(), end.host(), frame);
    }

    static AuthoredPortal sample(AuthoredPortal portal, Frames frames) {
        if (portal.mount() == null) return portal;
        var frame = frames.resolve(portal.pose().dimension().location(), portal.mount().vessel());
        return frame == null ? null : portal.placed(frame.world(portal.pose()));
    }

    static PortalViews.Root sample(PortalViews.Root root, Frames frames) {
        if (!root.mounted()) return root;
        var source = sample(root.source(), frames);
        var target = root.mirror() ? source : sample(root.target(), frames);
        if (source == null || target == null) return null;
        var workshop = root.workshop();
        if (workshop != null && source.frame() != null) {
            var portal = workshop.portal();
            workshop = new WorkshopView(portal.placed(source.frame().world(portal.pose())), workshop.facet());
        }
        return new PortalViews.Root(source, target, root.wispy(), root.volume(), workshop);
    }

    static boolean reachable(ServerPlayer player, BlockPos storage) {
        var ship = PortalShips.containing(player.level(), storage);
        if (ship == null) return !PortalShips.inStorage(player.level(), storage) && player.canReach(storage, 1);
        var eye = ship.current().local(player.getEyePosition());
        double reach = player.getBlockReach() + 1;
        return new net.minecraft.world.phys.AABB(ship.local(storage)).distanceToSqr(eye) <= reach * reach;
    }

    static PortalBlueprint local(PortalBlueprint blueprint, PortalShips.Ship ship) {
        var markers = blueprint.markers();
        return new PortalBlueprint(markers.movedTo(markers.dimension(), ship.local(markers.origin())),
            blueprint.shape(), blueprint.front());
    }

    static PortalMount support(ServerLevel level, PortalBlueprint blueprint, PortalShips.Ship ship) {
        BlockPos support = null;
        for (var pos : blueprint.markers().blocks()) {
            if (!owns(level, ship, pos)) throw new IllegalArgumentException("The markers must belong to one ship.");
            for (var side : Direction.values()) {
                var adjacent = pos.relative(side);
                if ((support == null || adjacent.compareTo(support) < 0) && level.getBlockState(adjacent).is(OpticsPortals.SUPPORT.get())
                    && owns(level, ship, adjacent)) support = adjacent;
            }
        }
        if (support == null) throw new IllegalArgumentException("Place a Portal Support touching a Portal Block on the ship.");
        return ship.mount(support);
    }

    private static boolean owns(ServerLevel level, PortalShips.Ship ship, BlockPos storage) {
        var owner = PortalShips.containing(level, storage);
        return owner != null && owner.id().equals(ship.id());
    }

    static PortalPair.Opening capture(MinecraftServer server, PortalPair.Opening opening) {
        if (opening.mount() != null || !PortalShips.available()) return opening;
        var level = server.getLevel(ResourceKey.create(Registries.DIMENSION, opening.dimension()));
        if (level == null || !PortalShips.inStorage(level, opening.origin())) return opening;
        var ship = PortalShips.containing(level, opening.origin());
        if (ship == null || !owns(level, ship, opening.farCorner())) throw new IllegalArgumentException("Choose one loaded ship.");
        var support = opening.origin().relative(opening.facing().getOpposite());
        if (!owns(level, ship, support) || level.getBlockState(support).isAir())
            throw new IllegalArgumentException("Choose a supporting block on the ship.");
        return new PortalPair.Opening(opening.dimension(), ship.local(opening.origin()), opening.facing(),
            opening.width(), opening.height(), ship.mount(support));
    }

    static void validate(ServerLevel level, PortalPair.Opening opening) {
        var mount = opening.mount();
        var ship = PortalShips.get(level, mount.vessel());
        if (ship == null || !owns(level, ship, ship.storage(opening.origin())) || !owns(level, ship, ship.storage(opening.farCorner()))
            || !owns(level, ship, ship.storage(mount.support())) || level.getBlockState(ship.storage(mount.support())).isAir())
            throw new IllegalArgumentException("The ship or its supporting block is unavailable.");
        for (var corner : new BlockPos[]{opening.origin(), opening.farCorner()}) {
            var world = BlockPos.containing(ship.current().world(Vec3.atCenterOf(corner)));
            if (!level.isInWorldBounds(world) || !level.getWorldBorder().isWithinBounds(world))
                throw new IllegalArgumentException("The mounted opening is outside the world.");
        }
    }

    static void maintain(MinecraftServer server) {
        if (!PortalShips.available()) return;
        var store = PortalStore.get(server);
        for (var level : server.getAllLevels()) {
            for (var id : java.util.List.copyOf(store.mounted(level.dimension().location()))) {
                var pair = store.find(id);
                if (pair == null || PortalBoarding.backed(server, pair)) continue;
                var end = pair.end(id);
                var mount = end.opening().mount();
                var ship = PortalShips.get(level, mount.vessel());
                if (ship == null) continue;
                var support = ship.storage(mount.support());
                if (!level.hasChunkAt(support)) continue;
                var state = level.getBlockState(support);
                if (state.isAir() || end.host() != null && !net.minecraft.core.registries.BuiltInRegistries.BLOCK
                    .getKey(state.getBlock()).equals(end.host().block())) PortalServiceImpl.of(server).remove(id);
            }
        }
        for (var portal : store.authored()) {
            if (portal.mount() == null) continue;
            var level = server.getLevel(portal.pose().dimension());
            var ship = level == null ? null : PortalShips.get(level, portal.mount().vessel());
            if (ship == null) continue;
            var pos = ship.storage(portal.mount().support());
            if (level.hasChunkAt(pos) && !level.getBlockState(pos).is(OpticsPortals.SUPPORT.get()))
                PortalServiceImpl.of(server).remove(portal.id());
        }
    }

    static void removed(art.arcane.portalforge.api.PortalShipRemoved event) {
        var server = event.level().getServer();
        var store = PortalStore.get(server);
        var service = PortalServiceImpl.of(server);
        for (var portal : store.authored()) {
            if (portal.mount() != null && portal.mount().vessel().equals(event.vessel())) service.remove(portal.id());
        }
        for (var id : java.util.List.copyOf(store.mounted(event.level().dimension().location()))) {
            var pair = store.find(id);
            if (pair != null && pair.end(id).opening().mount().vessel().equals(event.vessel())) service.remove(id);
        }
    }

    static void moved(PortalShipMove event) {
        var level = event.level();
        var store = PortalStore.get(level.getServer());
        for (var pair : store.pairs()) {
            if (event.isHandled(pair.first().id())) continue;
            for (var end : new PortalPair.End[]{pair.first(), pair.second()}) {
                if (end == null || !level.dimension().location().equals(end.opening().dimension())) continue;
                var opening = end.opening();
                var old = opening.mount() == null ? null : PortalShips.get(level, opening.mount().vessel());
                if (old == null && opening.mount() != null) continue;
                var support = old != null ? old.storage(opening.mount().support()) : end.host() != null
                    ? opening.origin() : opening.origin().relative(opening.facing().getOpposite());
                if (!event.moved(support)) continue;
                var destination = event.destination(support);
                if (level.getBlockState(destination).isAir()) continue;
                var ship = PortalShips.containing(level, destination);
                if (ship == null && PortalShips.inStorage(level, destination)) continue;
                var next = remap(event, end, old, ship, destination);
                store.reanchor(level.getServer(), store.find(end.id()), next);
            }
        }
        for (var portal : store.authored()) {
            var pose = portal.pose();
            if (!level.dimension().equals(pose.dimension())) continue;
            var old = portal.mount() == null ? null : PortalShips.get(level, portal.mount().vessel());
            if (portal.mount() != null && old == null) continue;
            var support = old == null ? movedSupport(event, portal) : old.storage(portal.mount().support());
            if (support == null || !event.moved(support)) continue;
            var destination = event.destination(support);
            if (!level.getBlockState(destination).is(OpticsPortals.SUPPORT.get())) continue;
            var ship = PortalShips.containing(level, destination);
            if (ship == null && PortalShips.inStorage(level, destination)) continue;
            var center = event.point(support, old == null ? pose.center() : old.storage(pose.center()));
            var remapped = WorkshopPose.of(pose.dimension(), ship == null ? center : ship.local(center),
                event.orientation().mul(pose.rotation()));
            store.putAuthored(portal.anchored(remapped, ship == null ? null : ship.mount(destination)));
        }
    }

    static PortalPair.End remap(PortalShipMove event, PortalPair.End end, PortalShips.Ship old,
                                PortalShips.Ship ship, BlockPos destination) {
        var opening = end.opening();
        var mount = ship == null ? null : ship.mount(destination);
        if (end.host() != null) {
            var host = new PortalHostFace(end.host().block(), event.rotation().rotate(end.host().face()));
            return PortalPair.End.onFace(end.id(), opening.dimension(), ship == null ? destination : ship.local(destination), host)
                .mounted(mount);
        }
        var start = event.destination(old == null ? opening.origin() : old.storage(opening.origin()));
        var last = event.destination(old == null ? opening.farCorner() : old.storage(opening.farCorner()));
        var next = PortalPair.Opening.between(opening.dimension(), event.rotation().rotate(opening.facing()),
            ship == null ? start : ship.local(start), ship == null ? last : ship.local(last));
        var motion = end.motion();
        var rotated = new PortalMotion(rotate(event, motion.from()), rotate(event, motion.to()), motion.startTick(),
            motion.durationTicks(), motion.easing(), motion.repeat());
        return new PortalPair.End(end.id(), next, rotated).mounted(mount);
    }

    private static PortalPlacement rotate(PortalShipMove event, PortalPlacement placement) {
        var offset = event.rotation().rotate(Direction.EAST);
        var depth = event.rotation().rotate(Direction.SOUTH);
        return placement.withOffset(offset.getStepX() * placement.x() + depth.getStepX() * placement.z(), placement.y(),
            offset.getStepZ() * placement.x() + depth.getStepZ() * placement.z());
    }

    private static BlockPos movedSupport(PortalShipMove event, AuthoredPortal portal) {
        BlockPos support = null;
        var blueprint = portal.blueprint();
        for (var cell : blueprint.markers().blocks()) {
            var local = Vec3.atCenterOf(cell.subtract(blueprint.markers().origin()));
            var world = BlockPos.containing(portal.pose().worldPoint(blueprint, local));
            for (var side : Direction.values()) {
                var adjacent = world.relative(side);
                if (event.moved(adjacent) && (support == null || adjacent.compareTo(support) < 0)
                    && event.level().getBlockState(event.destination(adjacent)).is(OpticsPortals.SUPPORT.get())) support = adjacent;
            }
        }
        return support;
    }
}
