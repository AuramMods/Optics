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
    private final Set<PortalSection.Key> dirty = new LinkedHashSet<>();
    private final Set<PortalSection.Key> roots = new LinkedHashSet<>();
    private final Set<PortalSection.Key> children = new LinkedHashSet<>();
    private long epoch;

    void beginFrame() {
        if (epoch != ClientPortalViews.captureGeneration()) {
            close();
            epoch = ClientPortalViews.captureGeneration();
        }
    }

    void prioritize(PortalSection.Key key, boolean root) {
        (root ? roots : children).add(key);
    }

    void clearPriorities() {
        roots.clear();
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
    private int indexQuads;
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

    void collectChanges() {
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
        if (now == generation) {
            return;
        }
        generation = now;
        dirty.removeIf(key -> ClientPortalViews.section(key) == null);
        sections.entrySet().removeIf(entry -> {
            if (ClientPortalViews.section(entry.getKey()) != null) {
                return false;
            }
            entry.getValue().release();
            if (entry.getValue().mesh() != null) markShadowDirty(entry.getKey().dimension());
            if (entry.getValue().drawable()) nearCoverage.remove(entry.getKey().dimension());
            removeTranslucent(entry.getKey());
            return true;
        });
        for (var key : ClientPortalViews.sectionKeys()) {
            Resident current = sections.get(key);
            if (current == null || !current.inputs().current(key)) {
                dirty.add(key);
            }
        }
    }

    boolean hasMeshWork() {
        PortalLoadTrace.add(PortalLoadTrace.Field.dirty, dirty.size());
        PortalLoadTrace.add(PortalLoadTrace.Field.building, pending != null ? 1 : 0);
        return pending != null ? pending.build().isDone() : !dirty.isEmpty();
    }

    void updateMeshes() {
        if (pending != null && pending.build().isDone()) {
            var job = pending;
            pending = null;
            if (job.inputs().current(job.key())) {
                try {
                    var built = job.build().join();
                    GpuMesh mesh = built.vertices().hasRemaining() ? upload(built.vertices(), false, built.opaqueCameras()) : null;
                    GpuMesh translucent = built.translucents().hasRemaining() ? upload(built.translucents(), false, built.translucentCameras()) : null;
                    removeTranslucent(job.key());
                    if (translucent != null) translucents.put(job.key(), translucent);
                    replace(job.key(), new Resident(job.inputs(), mesh, built.rotors(), true));
                } catch (CompletionException exception) {
                    LOGGER.error("Could not build portal section {}", job.key(), exception.getCause());
                    removeTranslucent(job.key());
                    replace(job.key(), new Resident(job.inputs(), null, List.of(), false));
                }
            } else PortalLoadTrace.add(PortalLoadTrace.Field.stale, 1);
        }
        // Complete cheap air entries together. Keep expensive model builds asynchronous and serial.
        for (int i = 0; i < 16 && pending == null && !dirty.isEmpty(); i++) {
            var key = roots.stream().filter(dirty::contains).findFirst().orElseGet(() ->
                children.stream().filter(dirty::contains).findFirst().orElseGet(() -> dirty.iterator().next()));
            dirty.remove(key);
            var resident = sections.get(key);
            if (resident != null && resident.inputs().current(key)) continue;
            var game = Minecraft.getInstance();
            var biomes = game.level.registryAccess().registryOrThrow(Registries.BIOME);
            var environment = ClientPortalViews.meshEnvironment(key);
            var biomeKey = key.dimension().equals(Level.NETHER.location()) ? Biomes.NETHER_WASTES
                : key.dimension().equals(Level.END.location()) ? Biomes.THE_END : Biomes.PLAINS;
            Biome biome = environment == null ? biomes.getOrThrow(biomeKey)
                : biomes.getOptional(ResourceKey.create(Registries.BIOME, environment.biome())).orElseGet(() -> biomes.getOrThrow(biomeKey));
            var inputs = new PortalTerrainMesh(key, biome, environment);
            if (inputs.empty()) {
                removeTranslucent(key);
                replace(key, new Resident(inputs, null, List.of(), true));
            } else {
                var renderer = game.getBlockRenderer();
                PortalLoadTrace.add(PortalLoadTrace.Field.builds, 1);
                pending = new Pending(key, inputs, CompletableFuture.supplyAsync(() -> inputs.build(renderer), Util.backgroundExecutor()));
            }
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
        bindIndices(vertices.remaining() / (PortalTerrainMesh.STRIDE * 4));
        return previous;
    }

    private GpuMesh upload(ByteBuffer source) {
        return upload(source, false);
    }

    private GpuMesh upload(ByteBuffer source, boolean animated) {
        return upload(source, animated, Map.of());
    }

    private GpuMesh upload(ByteBuffer source, boolean animated, Map<BlockPos, PortalTerrainMesh.IndexRange> cameras) {
        int stride = animated ? PortalBogeyMotion.STRIDE : PortalTerrainMesh.STRIDE;
        if (source.remaining() % (stride * 4) != 0) {
            throw new IllegalStateException("Portal block geometry must contain complete quads");
        }
        int quads = source.remaining() / (stride * 4);
        int vao = glGenVertexArrays();
        int vbo = glGenBuffers();
        glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        ByteBuffer nativeVertices = MemoryUtil.memAlloc(source.remaining());
        long copyStart = PortalLoadTrace.start();
        try {
            nativeVertices.put(source).flip();
            glBufferData(GL_ARRAY_BUFFER, nativeVertices, GL_STATIC_DRAW);
            uploads++;
            uploadedBytes += nativeVertices.remaining();
            PortalLoadTrace.add(PortalLoadTrace.Field.bytes, nativeVertices.remaining());
            PortalLoadTrace.elapsed(PortalLoadTrace.Field.copyNs, copyStart);
        } finally {
            MemoryUtil.memFree(nativeVertices);
        }
        bindIndices(quads);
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
        return new GpuMesh(vao, vbo, quads * 6, cameras);
    }

    private void bindIndices(int quads) {
        if (indices == 0) {
            indices = glGenBuffers();
        }
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, indices);
        if (indexQuads >= quads) {
            return;
        }
        int capacity = Math.max(indexQuads * 2, quads);
        PortalLoadTrace.add(PortalLoadTrace.Field.indexBytes, capacity * 24L);
        var data = MemoryUtil.memAllocInt(capacity * 6);
        try {
            for (int quad = 0; quad < capacity; quad++) {
                int v = quad * 4;
                data.put(v).put(v + 1).put(v + 2).put(v + 2).put(v + 3).put(v);
            }
            glBufferData(GL_ELEMENT_ARRAY_BUFFER, data.flip(), GL_STATIC_DRAW);
            indexQuads = capacity;
        } finally {
            MemoryUtil.memFree(data);
        }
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
        generation = -1;
        if (pending != null) {
            pending.build().cancel(false);
            pending = null;
        }
        glDeleteBuffers(indices);
        indices = 0;
        indexQuads = 0;
    }

    record GpuMesh(int vao, int vbo, int indices, Map<BlockPos, PortalTerrainMesh.IndexRange> cameras) {
        void drawWithoutCamera(BlockPos lens) {
            glBindVertexArray(vao);
            var skip = lens == null || cameras.isEmpty() ? null : cameras.get(lens);
            if (skip == null) {
                glDrawElements(GL_TRIANGLES, indices, GL_UNSIGNED_INT, 0L);
                return;
            }
            if (skip.first() > 0) glDrawElements(GL_TRIANGLES, skip.first(), GL_UNSIGNED_INT, 0L);
            if (skip.end() < indices) glDrawElements(GL_TRIANGLES, indices - skip.end(), GL_UNSIGNED_INT,
                (long) skip.end() * Integer.BYTES);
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

    private record Pending(PortalSection.Key key, PortalTerrainMesh inputs, CompletableFuture<PortalTerrainMesh.Built> build) {}
}
