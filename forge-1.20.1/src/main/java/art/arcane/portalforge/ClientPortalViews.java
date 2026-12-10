package art.arcane.portalforge;

import com.mojang.logging.LogUtils;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = OpticsPortals.ID, value = Dist.CLIENT)
public final class ClientPortalViews {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<PortalSection.Key, PortalSection> SECTIONS = new HashMap<>();
    private static final Map<UUID, PortalEnvironments.Sample> ENVIRONMENTS = new HashMap<>();
    private static PortalViews.Snapshot snapshot;
    private static long sectionGeneration;

    private ClientPortalViews() {
    }

    static void replace(PortalViews.Snapshot next) {
        snapshot = next;
        var targets = new HashSet<UUID>();
        for (var root : next.roots()) {
            targets.add(root.target().id());
        }
        if (ENVIRONMENTS.keySet().retainAll(targets)) {
            sectionGeneration++;
        }
        LOGGER.debug("Received {} portal views in {}", next.roots().size(), next.dimension());
    }

    static List<PortalViews.Root> roots(ResourceLocation dimension) {
        return snapshot != null && snapshot.dimension().equals(dimension) ? snapshot.roots() : List.of();
    }

    static long sectionGeneration() {
        return sectionGeneration;
    }

    static Set<PortalSection.Key> sectionKeys() {
        return SECTIONS.keySet();
    }

    static PortalSection section(PortalSection.Key key) {
        return SECTIONS.get(key);
    }

    static PortalEnvironments.Sample environment(UUID target) {
        return ENVIRONMENTS.get(target);
    }

    static void updateEnvironment(PortalEnvironments.Sample sample) {
        if (snapshot == null || snapshot.roots().stream().noneMatch(root -> root.target().id().equals(sample.target())
            && root.target().opening().dimension().toString().equals(sample.state().world().dimensionKey()))) {
            return;
        }
        var previous = ENVIRONMENTS.get(sample.target());
        var state = sample.state();
        if (previous == null || previous.state().gameTime() < state.gameTime()) {
            ENVIRONMENTS.put(sample.target(), sample);
            if (previous == null || !MeshEnvironment.from(sample).equals(MeshEnvironment.from(previous))) {
                sectionGeneration++;
            }
            LOGGER.debug("Portal environment {} dimension={} biome={} time={} skylight={} rain={}", sample.target(),
                state.world().dimensionKey(), state.world().biomeKey(), state.world().clockTime(),
                state.dimension().hasSkyLight(), state.sky().rain());
        }
    }

    static MeshEnvironment meshEnvironment(PortalSection.Key key) {
        if (snapshot == null) {
            return null;
        }
        var section = SectionPos.of(key.section());
        PortalEnvironments.Sample nearest = null;
        int distance = Integer.MAX_VALUE;
        for (var root : snapshot.roots()) {
            var target = root.target();
            if (!target.opening().dimension().equals(key.dimension())) {
                continue;
            }
            var center = SectionPos.of(target.opening().origin());
            int dx = Math.abs(section.x() - center.x());
            int dy = Math.abs(section.y() - center.y());
            int dz = Math.abs(section.z() - center.z());
            if (Math.max(dx, Math.max(dy, dz)) > 1 || dx + dy + dz >= distance) {
                continue;
            }
            var sample = ENVIRONMENTS.get(target.id());
            if (sample != null) {
                nearest = sample;
                distance = dx + dy + dz;
            }
        }
        return nearest == null ? null : MeshEnvironment.from(nearest);
    }

    record MeshEnvironment(ResourceLocation biome, int minY, int height) {
        static MeshEnvironment from(PortalEnvironments.Sample sample) {
            var state = sample.state();
            return new MeshEnvironment(ResourceLocation.tryParse(state.world().biomeKey()),
                state.dimension().minY(), state.dimension().height());
        }
    }

    static void update(PortalSection next) {
        PortalSection previous = SECTIONS.get(next.key());
        if (previous == null || next.revision() > previous.revision()) {
            SECTIONS.put(next.key(), next);
            sectionGeneration++;
            LOGGER.debug("Received portal section {} revision {}", next.key(), next.revision());
        }
    }

    static void drop(PortalSection.Key key) {
        if (SECTIONS.remove(key) != null) {
            sectionGeneration++;
            LOGGER.debug("Released portal section {}", key);
        }
    }

    @SubscribeEvent
    public static void onDisconnect(ClientPlayerNetworkEvent.LoggingOut event) {
        reset();
    }

    @SubscribeEvent
    public static void onPlayerReplaced(ClientPlayerNetworkEvent.Clone event) {
        reset();
    }

    private static void reset() {
        snapshot = null;
        SECTIONS.clear();
        ENVIRONMENTS.clear();
        sectionGeneration++;
    }
}
