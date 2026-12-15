package art.arcane.portalforge;

import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalCrossing;
import art.arcane.optics.portal.PortalRegistry;
import art.arcane.portalforge.api.PortalMotion;
import art.arcane.portalforge.api.AuthoredPortal;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Saved pairs, mirrors and volume portals. The Optics registry indexes each endpoint at its block-aligned anchor; endpoints with a
 * placement are also tracked here so crossings can test their live pose.
 */
final class PortalStore extends SavedData {
    private final Map<UUID, PortalPair> pairs = new LinkedHashMap<>();
    private final Map<UUID, UUID> firstBySecond = new LinkedHashMap<>();
    private final Map<ResourceLocation, Set<UUID>> placed = new LinkedHashMap<>();
    private final Map<ResourceLocation, Set<UUID>> mounted = new LinkedHashMap<>();
    private final Map<UUID, VolumePortal> volumes = new LinkedHashMap<>();
    private final PortalRegistry<ResourceLocation> registry = new PortalRegistry<>();
    private final Map<UUID, AuthoredPortal> authored = new LinkedHashMap<>();

    boolean hasAuthored() { return !authored.isEmpty(); }

    Set<UUID> mounted(ResourceLocation dimension) { return mounted.getOrDefault(dimension, Set.of()); }

    boolean hasMounts() { return !mounted.isEmpty() || authored.values().stream().anyMatch(portal -> portal.mount() != null); }

    AuthoredPortal authored(UUID id) { return authored.get(id); }

    List<AuthoredPortal> authored() { return List.copyOf(authored.values()); }

    void putAuthored(AuthoredPortal portal) {
        authored.put(portal.id(), portal);
        revision++;
        setDirty();
    }

    boolean removeAuthored(UUID id) {
        var portal = authored.remove(id);
        if (portal == null) return false;
        if (portal.peer() != null) {
            var peer = authored.get(portal.peer());
            if (peer != null && id.equals(peer.peer())) putAuthored(peer.withPeer(null));
        }
        styles.remove(id);
        revision++;
        setDirty();
        return true;
    }

    final PortalStyles styles = new PortalStyles();
    private long revision;

    static PortalStore get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(PortalStore::load, PortalStore::new,
            OpticsPortals.ID);
    }

    static double time(MinecraftServer server) {
        return server.overworld().getGameTime();
    }

    PortalRegistry<ResourceLocation> registry() {
        return registry;
    }

    int pairCount() {
        return pairs.size();
    }

    List<PortalPair> pairs() {
        return List.copyOf(pairs.values());
    }

    long revision() {
        return revision;
    }

    PortalViews.Root link(UUID id) {
        PortalPair pair = find(id);
        if (pair.mirror()) return new PortalViews.Root(pair.first(), pair.first(), pair.wispy());
        return pair.first().id().equals(id) ? new PortalViews.Root(pair.first(), pair.second(), pair.wispy())
            : new PortalViews.Root(pair.second(), pair.first(), pair.wispy());
    }

    PortalPair find(UUID id) {
        return pairs.get(firstBySecond.getOrDefault(id, id));
    }

    PortalPair create(MinecraftServer server, PortalPair.Opening first, PortalPair.Opening second, boolean wispy) {
        return create(server, first, second, PortalAppearance.defaults(wispy));
    }

    PortalPair create(MinecraftServer server, PortalPair.Opening first, PortalPair.Opening second, PortalAppearance appearance) {
        first = ShipAnchors.capture(server, first);
        second = ShipAnchors.capture(server, second);
        validateOpening(server, first);
        validateOpening(server, second);
        PortalPair pair = PortalPair.create(first, second, appearance);
        add(pair);
        setDirty();
        return pair;
    }

    PortalPair createMirror(MinecraftServer server, PortalPair.Opening opening, PortalAppearance appearance) {
        opening = ShipAnchors.capture(server, opening);
        validateOpening(server, opening);
        PortalPair pair = PortalPair.mirror(opening, appearance);
        add(pair);
        setDirty();
        return pair;
    }

    static void validateOpening(MinecraftServer server, PortalPair.Opening opening) {
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, opening.dimension()));
        if (level != null && opening.mount() != null) {
            ShipAnchors.validate(level, opening);
            return;
        }
        if (level == null || !level.isInWorldBounds(opening.origin()) || !level.isInWorldBounds(opening.farCorner())
            || !level.getWorldBorder().isWithinBounds(opening.origin())
            || !level.getWorldBorder().isWithinBounds(opening.farCorner())) {
            throw new IllegalArgumentException("The opening is outside the destination world's bounds.");
        }
    }

    private void add(PortalPair pair) {
        PortalPair.End first = pair.first();
        PortalPair.End second = pair.second();
        if (find(first.id()) != null || second != null && find(second.id()) != null) {
            throw new IllegalArgumentException("Duplicate portal endpoint ID.");
        }
        register(pair);
        pairs.put(first.id(), pair);
        if (second != null) firstBySecond.put(second.id(), first.id());
        revision++;
    }

    private void register(PortalPair pair) {
        var shape = pair.appearance().shape();
        var first = pair.first();
        var second = pair.second();
        registry.add(first.opening().dimension(), first.opening().definition(first.id(),
            second == null ? null : second.id(), shape));
        track(first);
        if (second != null) {
            registry.add(second.opening().dimension(), second.opening().definition(second.id(), first.id(), shape));
            track(second);
        }
    }

    private void unregister(PortalPair pair) {
        registry.remove(pair.first().id());
        untrack(pair.first());
        if (pair.second() != null) {
            registry.remove(pair.second().id());
            untrack(pair.second());
        }
    }

    private void track(PortalPair.End end) {
        if (end.opening().mount() != null)
            mounted.computeIfAbsent(end.opening().dimension(), ignored -> new LinkedHashSet<>()).add(end.id());
        if (end.motion().isRest() && end.opening().mount() == null) return;
        placed.computeIfAbsent(end.opening().dimension(), ignored -> new LinkedHashSet<>()).add(end.id());
    }

    private void untrack(PortalPair.End end) {
        var hosts = mounted.get(end.opening().dimension());
        if (hosts != null && hosts.remove(end.id()) && hosts.isEmpty()) mounted.remove(end.opening().dimension());
        var ids = placed.get(end.opening().dimension());
        if (ids != null && ids.remove(end.id()) && ids.isEmpty()) placed.remove(end.opening().dimension());
    }

    private void replace(PortalPair previous, PortalPair next) {
        unregister(previous);
        register(next);
        pairs.put(next.first().id(), next);
        revision++;
        setDirty();
    }

    void setAppearance(PortalPair pair, PortalAppearance appearance) {
        if (pair.appearance().equals(appearance)) return;
        replace(pair, new PortalPair(pair.first(), pair.second(), appearance));
    }

    PortalPair setMotion(PortalPair pair, UUID endpoint, PortalMotion motion) {
        var end = pair.end(endpoint);
        if (end == null) throw new IllegalArgumentException("The endpoint does not belong to this pair.");
        if (end.motion().equals(motion)) return pair;
        var next = pair.with(end.withMotion(motion));
        replace(pair, next);
        return next;
    }

    PortalPair move(MinecraftServer server, PortalPair pair, UUID endpoint, PortalPair.Opening opening, PortalMotion motion) {
        return reanchor(server, pair, new PortalPair.End(endpoint, ShipAnchors.capture(server, opening), motion));
    }

    PortalPair reanchor(MinecraftServer server, PortalPair pair, PortalPair.End replacement) {
        validateOpening(server, replacement.opening());
        var end = pair.end(replacement.id());
        if (end == null) throw new IllegalArgumentException("The endpoint does not belong to this pair.");
        if (end.equals(replacement)) return pair;
        var next = pair.with(replacement);
        replace(pair, next);
        return next;
    }

    void remove(PortalPair pair) {
        unregister(pair);
        pairs.remove(pair.first().id());
        styles.remove(pair.first().id());
        if (pair.second() != null) styles.remove(pair.second().id());
        if (pair.second() != null) firstBySecond.remove(pair.second().id());
        revision++;
        setDirty();
    }

    List<VolumePortal> volumes() {
        return List.copyOf(volumes.values());
    }

    VolumePortal volume(UUID id) {
        return id == null ? null : volumes.get(id);
    }

    VolumePortal createVolume(MinecraftServer server, VolumePortal volume) {
        validateVolume(server, volume);
        if (volumes.containsKey(volume.id()) || find(volume.id()) != null) {
            throw new IllegalArgumentException("Duplicate portal ID.");
        }
        volumes.put(volume.id(), volume);
        revision++;
        setDirty();
        return volume;
    }

    VolumePortal replaceVolume(MinecraftServer server, VolumePortal next) {
        var previous = volumes.get(next.id());
        if (previous == null) throw new IllegalArgumentException("No volume portal " + next.id() + ".");
        if (previous.equals(next)) return previous;
        validateVolume(server, next);
        volumes.put(next.id(), next);
        revision++;
        setDirty();
        return next;
    }

    VolumePortal removeVolume(UUID id) {
        var removed = volumes.remove(id);
        if (removed != null) {
            styles.remove(id);
            revision++;
            setDirty();
        }
        return removed;
    }

    /** Volumes in {@code dimension} whose box is within {@code range} blocks of {@code point}, nearest first. */
    List<VolumePortal> volumesNear(ResourceLocation dimension, double x, double y, double z, double range) {
        var result = new ArrayList<VolumePortal>();
        for (var volume : volumes.values()) {
            if (!volume.dimension().equals(dimension)) continue;
            if (distanceSquared(volume, x, y, z) <= range * range) result.add(volume);
        }
        result.sort(java.util.Comparator.<VolumePortal>comparingDouble(volume -> distanceSquared(volume, x, y, z))
            .thenComparing(VolumePortal::id));
        return result;
    }

    private static double distanceSquared(VolumePortal volume, double x, double y, double z) {
        var bounds = volume.volume().bounds();
        double dx = Math.max(0, Math.max(bounds.minX - x, x - bounds.maxX));
        double dy = Math.max(0, Math.max(bounds.minY - y, y - bounds.maxY));
        double dz = Math.max(0, Math.max(bounds.minZ - z, z - bounds.maxZ));
        return dx * dx + dy * dy + dz * dz;
    }

    private static void validateVolume(MinecraftServer server, VolumePortal volume) {
        var source = volume.volume();
        inBounds(server, volume.dimension(), source.origin(), source.farCorner(), "The volume");
        inBounds(server, volume.targetDimension(), volume.targetOrigin(), volume.targetFarCorner(), "The volume's destination");
    }

    private static void inBounds(MinecraftServer server, ResourceLocation dimension, net.minecraft.core.BlockPos min,
                                 net.minecraft.core.BlockPos max, String what) {
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, dimension));
        if (level == null) throw new IllegalArgumentException("Unknown dimension " + dimension + ".");
        if (!level.isInWorldBounds(min) || !level.isInWorldBounds(max) || !level.getWorldBorder().isWithinBounds(min)
            || !level.getWorldBorder().isWithinBounds(max)) {
            throw new IllegalArgumentException(what + " is outside the world's bounds.");
        }
    }

    /**
     * The first endpoint a segment crosses at its live pose. Coordinates in the result are in the endpoint's
     * unplaced space, where its Optics definition applies.
     */
    Hit firstCrossing(net.minecraft.server.level.ServerPlayer player, double time, Vec3d start, Vec3d end, Vec3d velocity, Vec3d look,
                      boolean includeMirrors) {
        return firstCrossing(player, time, start, end, velocity, look, includeMirrors, false);
    }

    Hit firstCrossing(net.minecraft.server.level.ServerPlayer player, double time, Vec3d start, Vec3d end, Vec3d velocity, Vec3d look,
                      boolean includeMirrors, boolean sweep) {
        var dimension = player.serverLevel().dimension().location();
        boolean posed = PortalViews.supportsPoses(player);
        var movable = placed.getOrDefault(dimension, Set.of());
        var frames = ShipAnchors.server(player.server);
        Hit best = null;
        var fixed = new ArrayList<PortalCrossing>();
        if (!sweep) registry.crossings(dimension, start, end, velocity, look, fixed);
        for (var crossing : fixed) {
            var id = crossing.portal().id();
            var pair = find(id);
            if (movable.contains(id) || !includeMirrors && (pair.mirror() || pair.faceBound() || PortalBoarding.backed(player.server, pair))) continue;
            if (!posed && (pair.mirror() || !pair.target(id).motion().isRest())) continue;
            if (pair.target(id).opening().mount() != null && (!PortalViews.supportsShips(player)
                || ShipAnchors.sample(pair.target(id), frames) == null)) continue;
            best = new Hit(pair, pair.end(id), PortalPose.of(pair.end(id), time), crossing);
            break;
        }
        if (!posed) return best;
        for (var id : movable) {
            var pair = find(id);
            if (!includeMirrors && (pair.end(id).opening().mount() != null) != sweep) continue;
            if (!includeMirrors && (pair.mirror() || pair.faceBound() || PortalBoarding.backed(player.server, pair))) continue;
            if (link(id).mounted() && (!PortalViews.supportsShips(player) || ShipAnchors.sample(pair.target(id), frames) == null)) continue;
            var endpoint = ShipAnchors.sample(pair.end(id), frames);
            if (endpoint == null) continue;
            var pose = PortalPose.of(endpoint, time);
            var unplace = pose.unplace();
            var path = PortalBoarding.sweep(player.serverLevel(), sweep ? endpoint.opening().mount() : null,
                new net.minecraft.world.phys.Vec3(start.x(),start.y(),start.z()),new net.minecraft.world.phys.Vec3(end.x(),end.y(),end.z()));
            var last = path.at(0);
            for (int step = 1; step <= path.steps(); step++) {
                var next = path.at(step);
                var crossing = registry.get(id).crossing(point(unplace, new Vec3d(last.x,last.y,last.z)),
                    point(unplace, new Vec3d(next.x,next.y,next.z)), velocity == null ? null : direction(unplace, velocity),
                    look == null ? null : direction(unplace, look));
                last = next;
                if (crossing == null) continue;
                double fraction = path.fraction(step, crossing.fraction());
                if (best == null || fraction < best.crossing().fraction()) {
                    best = new Hit(pair, endpoint, pose, new PortalCrossing(crossing.portal(), crossing.crossing(), crossing.column(), crossing.row(), fraction));
                }
                break;
            }
        }
        return best;
    }

    private static Vec3d point(org.joml.Matrix4x3d transform, Vec3d point) {
        var result = transform.transformPosition(new Vector3d(point.x(), point.y(), point.z()));
        return new Vec3d(result.x, result.y, result.z);
    }

    private static Vec3d direction(org.joml.Matrix4x3d transform, Vec3d vector) {
        var result = transform.transformDirection(new Vector3d(vector.x(), vector.y(), vector.z()));
        return new Vec3d(result.x, result.y, result.z);
    }

    /** A crossing of {@code endpoint} at {@code pose}. {@code crossing} is in the endpoint's unplaced space. */
    record Hit(PortalPair pair, PortalPair.End endpoint, PortalPose pose, PortalCrossing crossing) {}

    private static PortalStore load(CompoundTag tag) {
        PortalStore store = new PortalStore();
        ListTag saved = tag.getList("pairs", Tag.TAG_COMPOUND);
        for (int i = 0; i < saved.size(); i++) {
            store.add(PortalPair.load(saved.getCompound(i)));
        }
        ListTag volumes = tag.getList("volumes", Tag.TAG_COMPOUND);
        for (int i = 0; i < volumes.size(); i++) {
            var volume = VolumePortal.load(volumes.getCompound(i));
            store.volumes.put(volume.id(), volume);
        }
        var authored = tag.getList("workshop", Tag.TAG_COMPOUND);
        for (int i = 0; i < authored.size(); i++) {
            var portal = WorkshopCodec.read(authored.getCompound(i));
            store.authored.put(portal.id(), portal);
        }
        store.styles.load(tag.getCompound("renderStyles"));
        return store;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        ListTag saved = new ListTag();
        for (PortalPair pair : pairs.values()) {
            saved.add(pair.save());
        }
        tag.put("pairs", saved);
        if (!volumes.isEmpty()) {
            ListTag savedVolumes = new ListTag();
            volumes.values().forEach(volume -> savedVolumes.add(volume.save()));
            tag.put("volumes", savedVolumes);
        }
        if (!authored.isEmpty()) {
            var objects = new ListTag();
            authored.values().forEach(p -> objects.add(WorkshopCodec.save(p)));
            tag.put("workshop", objects);
        }
        styles.save(tag);
        return tag;
    }
}
