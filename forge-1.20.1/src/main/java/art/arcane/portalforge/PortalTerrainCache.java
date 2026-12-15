package art.arcane.portalforge;

import com.mojang.logging.LogUtils;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.state.BlockState;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.lwjgl.opengl.GL33C.*;

/** Shares one GPU mesh per streamed section with every view of that section. */
final class PortalTerrainCache implements AutoCloseable {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long[] NO_SECTIONS = {};

    private final Map<PortalSection.Key, Resident> sections = new HashMap<>();
    private final Map<PortalSection.Key, GpuMesh> translucents = new HashMap<>();
    private final Map<ResourceLocation, long[]> nearCoverage = new HashMap<>();
    private final Map<ResourceLocation, Long> shadowRevisions = new HashMap<>();
    private final Map<BlockState, GpuMesh> rotorMeshes = new HashMap<>();
    private final Map<UUID, ActorMesh> actors = new HashMap<>();
    private final Map<PortalContraptions.BogeyStyle, ActorMesh> bogeyMeshes = new HashMap<>();
    private final PortalMeshQueue<PortalSection.Key> dirty = new PortalMeshQueue<>();
    private final Set<PortalSection.Key> roots = new LinkedHashSet<>();
    private final Set<PortalSection.Key> nearby = new LinkedHashSet<>();
    private final Set<PortalSection.Key> children = new LinkedHashSet<>();
    private final PortalLightVolume lights;
    private final PortalShadowAtlas shadows;
    private long epoch;

    PortalTerrainCache(PortalLightVolume lights, PortalShadowAtlas shadows) {
        this.lights = lights;
        this.shadows = shadows;
    }

    boolean beginFrame() {
        ClientPortalViews.trackMovement();
        boolean reset = epoch != ClientPortalViews.captureGeneration() || (generation >= 0 && generation != ClientPortalViews.sectionGeneration()
            && ClientPortalViews.changeAfter(generation) == null);
        if (reset) {
            close();
            lights.resetRegions();
            shadows.resetTiles();
            epoch = ClientPortalViews.captureGeneration();
        }
        collectChanges();
        expire(System.nanoTime());
        if (PortalLoadTrace.ENABLED) {
            long bytes = retainedBytes + (staging == null ? 0 : staging.capacity()) + (indices == 0 ? 0 : INDEX_BYTES);
            for (var resident : sections.values()) if (resident.mesh() != null) bytes += resident.mesh().bytes();
            for (var mesh : translucents.values()) bytes += mesh.bytes();
            if (pending != null) bytes += pending.bytes();
            PortalLoadTrace.add(PortalLoadTrace.Field.residentBytes, bytes);
            PortalLoadTrace.add(PortalLoadTrace.Field.retainedBytes, retainedBytes);
        }
        return reset;
    }

    void prioritize(PortalSection.Key key, boolean root) {
        (root ? roots : children).add(key);
        if (root && dirty.size() != 0) {
            for (var direction : Direction.values()) nearby.add(new PortalSection.Key(key.dimension(), SectionPos.offset(key.section(), direction)));
        }
    }

    void clearPriorities() {
        roots.clear();
        nearby.clear();
        children.clear();
    }

    boolean coherent(PortalSection.Key center, long elapsed) {
        if (!sections.get(center).inputs().current(center)) return false;
        if (elapsed >= 2_000_000_000L) return true;
        int ready = 0;
        for (var direction : Direction.values()) {
            var key = new PortalSection.Key(center.dimension(), SectionPos.offset(center.section(), direction));
            var section = ClientPortalViews.section(key);
            if (section == null) continue;
            var adjacent = sections.get(key);
            if (adjacent != null && adjacent.drawable() && adjacent.inputs().current(key)) ready++;
            else if (!section.brick().isEmpty()) return false;
        }
        return ready >= 2;
    }
    private long generation = -1;
    private long actorGeneration = -1;
    private Pending pending;
    private int indices;
    private static final int INDEX_QUADS = 8192;
    private static final int INDEX_BYTES = INDEX_QUADS * 24;
    private ByteBuffer staging;
    private static final long RETENTION_BYTES = 32L << 20;
    private final LinkedHashMap<PortalSection.Key, Retained> retained = new LinkedHashMap<>();
    private long retainedBytes;
    private long uploads;
    private long uploadedBytes;

    Map<PortalSection.Key, Resident> sections() {
        return sections;
    }

    Map<PortalSection.Key, GpuMesh> translucents() {
        return translucents;
    }

    long[] nearCoverage(ResourceLocation dimension) {
        return nearCoverage.computeIfAbsent(dimension, world -> {
            var sectionsInWorld = sections.entrySet().stream()
                .filter(entry -> entry.getValue().drawable() && entry.getKey().dimension().equals(world))
                .mapToLong(entry -> entry.getKey().section()).toArray();
            return sectionsInWorld.length == 0 ? NO_SECTIONS : sectionsInWorld;
        });
    }

    long uploads() {
        return uploads;
    }

    long uploadedBytes() {
        return uploadedBytes;
    }

    long shadowRevision(ResourceLocation dimension) {
        return shadowRevisions.getOrDefault(dimension, 0L);
    }

    private void collectChanges() {
        long actorNow = ClientPortalActors.generation();
        if (actorGeneration != actorNow) {
            actorGeneration = actorNow;
            actors.entrySet().removeIf(entry -> {
                var actor = entry.getValue();
                if (actor.shape == ClientPortalActors.shape(entry.getKey())) return false;
                actor.release();
                return true;
            });
            bogeyMeshes.entrySet().removeIf(entry -> {
                if (ClientPortalActors.usesBogey(entry.getKey())) return false;
                entry.getValue().release();
                return true;
            });
        }
        long now = ClientPortalViews.sectionGeneration();
        if (pending != null && pending.build.isDone() && !pending.inputs.current(pending.key)) discardPending();
        if (now == generation) return;
        long time = System.nanoTime();
        boolean reconcile = generation < 0;
        var changed = new LinkedHashSet<PortalSection.Key>();
        while (generation >= 0 && generation < now) {
            var event = ClientPortalViews.changeAfter(generation++);
            if (event.key() == null) reconcile = true;
            else {
                if (event.dropped()) drop(event.key(), time);
                changed.add(event.key());
            }
        }
        generation = now;
        if (reconcile) {
            for (var key : ClientPortalViews.sectionKeys()) {
                var resident = sections.get(key);
                if (resident == null || !resident.inputs().current(key)) dirty.changed(key, true, time);
            }
        } else {
            for (var key : changed) {
                var center = SectionPos.of(key.section());
                for (int offsetY = -1; offsetY <= 1; offsetY++) for (int offsetZ = -1; offsetZ <= 1; offsetZ++) {
                    for (int offsetX = -1; offsetX <= 1; offsetX++) {
                        var neighbor = new PortalSection.Key(key.dimension(), SectionPos.asLong(center.x() + offsetX,
                            center.y() + offsetY, center.z() + offsetZ));
                        var section = ClientPortalViews.section(neighbor);
                        boolean direct = key.equals(neighbor);
                        if (section != null && (direct || !section.brick().isEmpty())) dirty.changed(neighbor, direct, time);
                    }
                }
            }
        }
    }

    private void drop(PortalSection.Key key, long time) {
        lights.dropped(key);
        dirty.remove(key);
        if (pending != null && pending.key.equals(key)) discardPending();
        var resident = sections.remove(key);
        if (resident == null) return;
        var translucent = translucents.remove(key);
        if (resident.drawable()) nearCoverage.remove(key.dimension());
        if (resident.mesh() != null) markShadowDirty(key.dimension());
        if (resident.mesh() == null && translucent == null) return;
        long bytes = resident.inputs().retainedBytes() + resident.rotors().size() * 96L
            + (resident.mesh() == null ? 0 : resident.mesh().bytes()) + (translucent == null ? 0 : translucent.bytes());
        var old = retained.remove(key);
        if (old != null) evict(old);
        retained.put(key, new Retained(resident, translucent, time, bytes));
        retainedBytes += bytes;
        expire(time);
    }

    private void expire(long time) {
        if (retained.isEmpty()) return;
        var entries = retained.values().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            if (retainedBytes <= RETENTION_BYTES && time - entry.time < 3_000_000_000L) break;
            entries.remove();
            evict(entry);
        }
    }

    private void evict(Retained entry) {
        entry.resident.release();
        if (entry.translucent != null) entry.translucent.release();
        retainedBytes -= entry.bytes;
    }

    private void discardPending() {
        if (!pending.build.isDone()) return;
        pending.release();
        pending = null;
        PortalLoadTrace.add(PortalLoadTrace.Field.stale, 1);
    }

    boolean hasMeshWork() {
        PortalLoadTrace.add(PortalLoadTrace.Field.dirty, dirty.size());
        PortalLoadTrace.add(PortalLoadTrace.Field.building, pending != null ? 1 : 0);
        return pending != null ? pending.build.isDone() : dirty.size() != 0;
    }

    void updateMeshes() {
        if (indices == 0) {
            if (!PortalFrameBudget.FRAME.take(PortalFrameBudget.Work.MESH, INDEX_BYTES)) return;
            try {
                createIndices();
            } finally {
                PortalFrameBudget.FRAME.finish();
            }
        }
        if (pending != null) publish();
        for (int count = 0; count < 16 && pending == null && dirty.size() > 0; count++) {
            if (!PortalFrameBudget.FRAME.take(PortalFrameBudget.Work.MESH, 0)) break;
            try {
                var key = dirty.poll(System.nanoTime(), this::priority);
                if (key == null) break;
                schedule(key);
            } finally {
                PortalFrameBudget.FRAME.finish();
            }
        }
    }

    private int priority(PortalSection.Key key) {
        return roots.contains(key) ? 0 : nearby.contains(key) ? 1 : children.contains(key) ? 2 : 3;
    }

    private static boolean demanded(PortalSection.Key key, Set<PortalSection.Key> centers) {
        var section = SectionPos.of(key.section());
        for (var center : centers) {
            if (!center.dimension().equals(key.dimension())) continue;
            var target = SectionPos.of(center.section());
            if (Math.abs(section.x() - target.x()) <= 1 && Math.abs(section.y() - target.y()) <= 1
                    && Math.abs(section.z() - target.z()) <= 1) return true;
        }
        return false;
    }

    private void schedule(PortalSection.Key key) {
        var resident = sections.get(key);
        if (resident != null && resident.inputs().current(key)) return;
        var game = Minecraft.getInstance();
        var biomes = game.level.registryAccess().registryOrThrow(Registries.BIOME);
        var environment = ClientPortalViews.meshEnvironment(key);
        var biomeKey = key.dimension().equals(Level.NETHER.location()) ? Biomes.NETHER_WASTES
            : key.dimension().equals(Level.END.location()) ? Biomes.THE_END : Biomes.PLAINS;
        Biome biome = environment == null ? biomes.getOrThrow(biomeKey)
            : biomes.getOptional(ResourceKey.create(Registries.BIOME, environment.biome())).orElseGet(() -> biomes.getOrThrow(biomeKey));
        var inputs = new PortalTerrainMesh(key, biome, environment);
        var warm = retained.get(key);
        if (warm != null && (demanded(key, roots) || demanded(key, children)) && warm.resident.inputs().reusable(inputs)) {
            retained.remove(key);
            retainedBytes -= warm.bytes;
            removeTranslucent(key);
            if (warm.translucent != null) translucents.put(key, warm.translucent);
            replace(key, new Resident(inputs, warm.resident.mesh(), warm.resident.rotors(), true));
            PortalLoadTrace.add(PortalLoadTrace.Field.reusedMeshes, 1);
        } else if (inputs.empty()) {
            removeTranslucent(key);
            replace(key, new Resident(inputs, null, List.of(), true));
        } else {
            var renderer = game.getBlockRenderer();
            PortalLoadTrace.add(PortalLoadTrace.Field.builds, 1);
            pending = new Pending(key, inputs, CompletableFuture.supplyAsync(() -> inputs.build(renderer), Util.backgroundExecutor()));
        }
    }

    private void publish() {
        var job = pending;
        if (!job.build.isDone()) return;
        if (!job.inputs.current(job.key)) {
            discardPending();
            return;
        }
        try {
            var built = job.build.join();
            if (!job.opaque.advance(built.vertices(), built.opaqueCameras(), false)
                    || !job.transparent.advance(built.translucents(), built.translucentCameras(), false)) return;
            if (!job.inputs.current(job.key)) {
                discardPending();
                return;
            }
            removeTranslucent(job.key);
            if (job.transparent.mesh != null) translucents.put(job.key, job.transparent.mesh);
            replace(job.key, new Resident(job.inputs, job.opaque.mesh, built.rotors(), true));
            pending = null;
        } catch (CompletionException exception) {
            LOGGER.error("Could not build portal section {}", job.key, exception.getCause());
            job.release();
            pending = null;
            removeTranslucent(job.key);
            replace(job.key, new Resident(job.inputs, null, List.of(), false));
        }
    }

    GpuMesh rotor(BlockState state) {
        if (!rotorMeshes.containsKey(state)) {
            var data = PortalTerrainMesh.buildRotor(state);
            rotorMeshes.put(state, data.hasRemaining() ? upload(data) : null);
        }
        return rotorMeshes.get(state);
    }

    ActorMesh actor(PortalContraptions.Shape shape) {
        if (shape.bogey() != null) return bogeyMeshes.computeIfAbsent(shape.bogey(), this::buildBogey);
        ActorMesh actor = actors.get(shape.entity());
        if (actor == null) {
            long builds = actors.values().stream().filter(value -> value.build != null).count();
            if (builds >= 2) return null;
            var dispatcher = Minecraft.getInstance().getBlockRenderer();
            var build = CompletableFuture.supplyAsync(() -> PortalTerrainMesh.buildActor(dispatcher, shape),
                Util.backgroundExecutor());
            actors.put(shape.entity(), new ActorMesh(shape, build));
            return null;
        }
        if (actor.build != null && actor.build.isDone()) {
            try {
                var built = actor.build.join();
                actor.radius = built.radius();
                if (built.vertices().hasRemaining()) actor.mesh = upload(built.vertices());
            } catch (CompletionException failure) {
                LOGGER.error("Could not bake portal contraption {}", shape.entity(), failure.getCause());
            } finally {
                actor.build = null;
            }
        }
        return actor;
    }

    private ActorMesh buildBogey(PortalContraptions.BogeyStyle style) {
        var actor = new ActorMesh(null, null);
        try {
            var built = PortalTerrainMesh.buildBogey(style);
            actor.radius = built.radius();
            actor.animated = built.animated();
            if (built.vertices().hasRemaining()) actor.mesh = upload(built.vertices(), actor.animated);
        } catch (RuntimeException | LinkageError failure) {
            LOGGER.error("Could not bake portal bogey {}", style.style(), failure);
        }
        return actor;
    }

    private void replace(PortalSection.Key key, Resident resident) {
        dirty.remove(key);
        Resident previous = sections.put(key, resident);
        if (resident.mesh() != null || previous != null && previous.mesh() != null) {
            markShadowDirty(key.dimension());
        }
        if ((previous != null && previous.drawable()) != resident.drawable()) {
            nearCoverage.remove(key.dimension());
        }
        if (previous != null) {
            previous.release();
        }
    }

    private void markShadowDirty(ResourceLocation dimension) {
        shadowRevisions.merge(dimension, 1L, Long::sum);
    }

    private void removeTranslucent(PortalSection.Key key) {
        var mesh = translucents.remove(key);
        if (mesh != null) mesh.release();
    }

    GpuMesh streamEntity(GpuMesh previous, ByteBuffer vertices) {
        if (previous == null) return upload(vertices);
        glBindVertexArray(previous.vao());
        glBindBuffer(GL_ARRAY_BUFFER, previous.vbo());
        glBufferData(GL_ARRAY_BUFFER, vertices, GL_STREAM_DRAW);
        return previous;
    }

    private GpuMesh upload(ByteBuffer source) {
        return upload(source, false);
    }

    private GpuMesh upload(ByteBuffer source, boolean animated) {
        var mesh = allocate(source.remaining(), animated, Map.of());
        while (source.hasRemaining()) transfer(mesh, source);
        return mesh;
    }

    private GpuMesh allocate(int size, boolean animated, Map<BlockPos, PortalTerrainMesh.IndexRange> cameras) {
        int stride = animated ? PortalBogeyMotion.STRIDE : PortalTerrainMesh.STRIDE;
        if (size % (stride * 4) != 0) {
            throw new IllegalStateException("Portal block geometry must contain complete quads");
        }
        int quads = size / (stride * 4);
        int vao = glGenVertexArrays();
        int vbo = glGenBuffers();
        glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glBufferData(GL_ARRAY_BUFFER, size, GL_STATIC_DRAW);
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, indices);
        uploads++;
        attribute(0, 3, GL_FLOAT, false, stride, 0);
        attribute(1, 4, GL_UNSIGNED_BYTE, true, stride, 12);
        attribute(2, 2, GL_FLOAT, false, stride, 16);
        attribute(3, 2, GL_UNSIGNED_SHORT, false, stride, 24);
        attribute(4, 3, GL_BYTE, true, stride, 28);
        glVertexAttribIPointer(5, 1, GL_UNSIGNED_BYTE, stride, 31);
        glEnableVertexAttribArray(5);
        if (animated) {
            for (int i = 0; i < 4; i++) attribute(6 + i, 3, GL_FLOAT, false, stride, 32 + i * 12);
            attribute(10, 2, GL_FLOAT, false, stride, 80);
        }
        return new GpuMesh(vao, vbo, quads * 6, cameras, size);
    }

    private void createIndices() {
        staging = MemoryUtil.memAlloc(PortalFrameBudget.UPLOAD);
        indices = glGenBuffers();
        glBindBuffer(GL_ARRAY_BUFFER, indices);
        var data = staging.asIntBuffer();
        for (int quad = 0; quad < INDEX_QUADS; quad++) {
            int base = quad * 4;
            data.put(base).put(base + 1).put(base + 2).put(base + 2).put(base + 3).put(base);
        }
        glBufferData(GL_ARRAY_BUFFER, data.flip(), GL_STATIC_DRAW);
        PortalLoadTrace.add(PortalLoadTrace.Field.indexBytes, INDEX_BYTES);
    }

    private void transfer(GpuMesh mesh, ByteBuffer source) {
        long start = PortalLoadTrace.start();
        int offset = mesh.size - source.remaining();
        int length = Math.min(staging.capacity(), source.remaining());
        staging.clear().put(0, source, source.position(), length).limit(length);
        glBindBuffer(GL_ARRAY_BUFFER, mesh.vbo);
        glBufferSubData(GL_ARRAY_BUFFER, offset, staging);
        source.position(source.position() + length);
        uploadedBytes += length;
        PortalLoadTrace.add(PortalLoadTrace.Field.bytes, length);
        PortalLoadTrace.elapsed(PortalLoadTrace.Field.copyNs, start);
    }

    private final class Transfer {
        GpuMesh mesh;

        boolean advance(ByteBuffer source, Map<BlockPos, PortalTerrainMesh.IndexRange> cameras, boolean animated) {
            while (source.hasRemaining()) {
                int length = Math.min(staging.capacity(), source.remaining());
                if (!PortalFrameBudget.FRAME.take(PortalFrameBudget.Work.MESH, length)) return false;
                try {
                    if (mesh == null) mesh = allocate(source.remaining(), animated, cameras);
                    transfer(mesh, source);
                } finally {
                    PortalFrameBudget.FRAME.finish();
                }
            }
            return true;
        }

        void release() { if (mesh != null) mesh.release(); }
        long bytes() { return mesh == null ? 0 : mesh.bytes(); }
    }

    private static void attribute(int index, int size, int type, boolean normalize, int stride, long offset) {
        glVertexAttribPointer(index, size, type, normalize, stride, offset);
        glEnableVertexAttribArray(index);
    }

    @Override
    public void close() {
        sections.values().forEach(Resident::release);
        sections.clear();
        translucents.values().forEach(GpuMesh::release);
        translucents.clear();
        nearCoverage.clear();
        shadowRevisions.clear();
        rotorMeshes.values().forEach(mesh -> {
            if (mesh != null) mesh.release();
        });
        rotorMeshes.clear();
        actors.values().forEach(ActorMesh::release);
        actors.clear();
        bogeyMeshes.values().forEach(ActorMesh::release);
        bogeyMeshes.clear();
        actorGeneration = -1;
        dirty.clear();
        clearPriorities();
        retained.values().forEach(this::evict);
        retained.clear();
        generation = -1;
        if (pending != null) {
            pending.release();
            pending = null;
        }
        glDeleteBuffers(indices);
        indices = 0;
        if (staging != null) MemoryUtil.memFree(staging);
        staging = null;
    }

    record GpuMesh(int vao, int vbo, int indices, Map<BlockPos, PortalTerrainMesh.IndexRange> cameras, int size) {
        long bytes() { return size + 256L + cameras.size() * 128L; }

        void draw(int first, int count) {
            glBindVertexArray(vao);
            for (int drawn = 0; drawn < count; drawn += INDEX_QUADS * 6) {
                int length = Math.min(INDEX_QUADS * 6, count - drawn);
                int base = (first + drawn) / 6 * 4;
                if (base == 0) glDrawElements(GL_TRIANGLES, length, GL_UNSIGNED_INT, 0L);
                else glDrawElementsBaseVertex(GL_TRIANGLES, length, GL_UNSIGNED_INT, 0L, base);
            }
        }

        void drawWithoutCamera(BlockPos lens) {
            var skip = lens == null || cameras.isEmpty() ? null : cameras.get(lens);
            if (skip == null) {
                draw(0, indices);
                return;
            }
            if (skip.first() > 0) draw(0, skip.first());
            if (skip.end() < indices) draw(skip.end(), indices - skip.end());
        }

        void release() {
            glDeleteVertexArrays(vao);
            glDeleteBuffers(vbo);
        }
    }

    record Resident(PortalTerrainMesh inputs, GpuMesh mesh, List<PortalTerrainMesh.Rotor> rotors, boolean drawable) {
        void release() {
            if (mesh != null) mesh.release();
        }
    }

    static final class ActorMesh {
        private final PortalContraptions.Shape shape;
        private CompletableFuture<PortalTerrainMesh.BuiltActor> build;
        GpuMesh mesh;
        float radius;
        boolean animated;

        private ActorMesh(PortalContraptions.Shape shape, CompletableFuture<PortalTerrainMesh.BuiltActor> build) {
            this.shape = shape;
            this.build = build;
        }

        private void release() {
            if (build != null) build.cancel(false);
            if (mesh != null) mesh.release();
        }
    }

    private record Retained(Resident resident, GpuMesh translucent, long time, long bytes) {}

    private final class Pending {
        final PortalSection.Key key;
        final PortalTerrainMesh inputs;
        final CompletableFuture<PortalTerrainMesh.Built> build;
        final Transfer opaque = new Transfer(), transparent = new Transfer();

        Pending(PortalSection.Key key, PortalTerrainMesh inputs, CompletableFuture<PortalTerrainMesh.Built> build) {
            this.key = key;
            this.inputs = inputs;
            this.build = build;
        }

        long bytes() {
            long bytes = opaque.bytes() + transparent.bytes();
            if (!build.isDone() || build.isCompletedExceptionally()) return bytes;
            var built = build.getNow(null);
            return bytes + built.vertices().capacity() + built.translucents().capacity();
        }

        void release() {
            build.cancel(false);
            opaque.release();
            transparent.release();
        }
    }
}
