package art.arcane.portalforge;

import art.arcane.optics.math.Vec3d;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceLocation;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.lwjgl.opengl.GL45C.*;

/** Light-space depth of resident destination casters. Each tile is shared by views of its world region. */
final class PortalShadowAtlas implements AutoCloseable {
    private static final boolean PROBE = Boolean.getBoolean("optics.portal.shadowProbe");
    private static final int TILES_PER_ROW = 4;
    private static final int TILE_SIZE = 512;
    private static final float HALF_WIDTH = 48.0F;
    private static final float HALF_DEPTH = 128.0F;
    private static final float CASTER_RADIUS = (float) Math.sqrt(2 * HALF_WIDTH * HALF_WIDTH + HALF_DEPTH * HALF_DEPTH);
    private static final int SUN_STEPS = 2048;
    private static final double SUN_STEP = 2 * Math.PI / SUN_STEPS;
    private static final int CELL_BLOCKS = 16;

    private final Tile[] tiles = new Tile[TILES_PER_ROW * TILES_PER_ROW];
    private final Map<Region, Tile> regions = new HashMap<>();
    private long frame;
    private int texture;
    private int framebuffer;
    private int motionTexture;
    private int motionFramebuffer;
    private int clearProgram;
    private int clearVao;
    private int casterProgram;
    private int casterProjection;
    private PortalCreateGeometry.Program casterGeometry;
    private long confirmedDraws;
    private long confirmedVoxyDraws;
    private int cursor;

    void changed(PortalSection.Key key, boolean removed) {
        for (var tile : tiles) {
            if (tile == null || !tile.region.world().equals(key.dimension())) continue;
            var section = SectionPos.of(key.section());
            var anchor = tile.region.anchor();
            float left = (float) (section.minBlockX() - anchor.x());
            float bottom = (float) (section.minBlockY() - anchor.y());
            float front = (float) (section.minBlockZ() - anchor.z());
            if (!tile.frustum.testAab(left, bottom, front, left + 16, bottom + 16, front + 16)) continue;
            tile.near++;
            if (removed) tile.invalidBefore = tile.near;
            tile.refresh.changed(frame);
        }
    }

    void beginFrame() {
        frame++;
        PortalLoadTrace.add(PortalLoadTrace.Field.residentBytes, (long) TILE_SIZE * TILE_SIZE * tiles.length * 4
            * ((texture == 0 ? 0 : 1) + (motionTexture == 0 ? 0 : 1)));
        for (var tile : tiles) {
            if (tile == null) continue;
            tile.apertures.clear();
            if (tile.pending && glGetQueryObjecti(tile.query, GL_QUERY_RESULT_AVAILABLE) != GL_FALSE) {
                tile.pending = false;
                if (glGetQueryObjecti(tile.query, GL_QUERY_RESULT) != GL_FALSE) {
                    if (!tile.valid() && tile.submitted.near() >= tile.invalidBefore) {
                        for (var path : tile.awaiting) PortalFrameCache.refreshPath(path);
                    }
                    tile.drawn = tile.submitted;
                    confirmedDraws++;
                    if (tile.drawn.voxy() != 0) confirmedVoxyDraws++;
                }
            }
            if (!tile.pending) tile.awaiting.clear();
        }
    }

    Sample request(BlissPortalMask.View view, BlissPortalTerrain.Destination path, float sunAngle, Vector4f sharedLight) {
        double azimuth;
        double elevation;
        if (sharedLight != null) {
            azimuth = Math.atan2(sharedLight.z, sharedLight.x);
            elevation = Math.atan2(sharedLight.y, Math.hypot(sharedLight.x, sharedLight.z));
        } else {
            azimuth = Math.sin(sunAngle) > 0 ? Math.PI : 0;
            elevation = Math.asin(Math.cos(sunAngle));
        }
        if (elevation <= 0) return null;
        var opening = view.root().target().opening();
        var anchor = path.focus();
        var region = new Region(opening.dimension(), cell(anchor.x()), cell(anchor.y()), cell(anchor.z()),
            (int) Math.round(azimuth / SUN_STEP) & (SUN_STEPS - 1), (int) Math.round(elevation / SUN_STEP), view.root().cameraBlock());
        var tile = regions.get(region);
        if (tile == null) {
            tile = allocate(region);
            if (tile == null) return null;
        }
        tile.used = frame;
        tile.apertures.add(new Aperture(view.path().key(), view.query()));
        var eye = path.eye().subtract(region.anchor());
        var toDestination = new Matrix4f(path.sourceRotation()).transpose().scale(path.sourceToDestinationScale())
            .setTranslation((float) eye.x(), (float) eye.y(), (float) eye.z());
        return new Sample(tile, new Matrix4f(tile.projection).mul(toDestination));
    }

    Frame render(BlissPortalMask mask, PortalTerrainCache cache, VoxyPortalTerrain voxy, PortalCreateGeometry create, PortalLivingGeometry living,
                 int gameFrame, MemoryStack stack) {
        int requested = 0;
        int reused = 0;
        int motionTiles = 0;
        int first = cursor;
        for (int offset = 0; offset < tiles.length; offset++) {
            var tile = tiles[(first + offset) % tiles.length];
            if (tile == null || tile.used != frame) continue;
            requested++;
            var visible = visibleAperture(tile, mask);
            if (visible == null) {
                if (tile.valid() && tile.drawn.near() == tile.near) reused++;
                continue;
            }
            if (framebuffer == 0) {
                PortalFrameBudget.FRAME.run(PortalFrameBudget.Work.SHADOW, this::prepare);
                continue;
            }
            long voxyVersion = voxy.prepareShadow(visible.path(), gameFrame, tile.index,
                tile.projection, tile.region.anchor(), CASTER_RADIUS, TILE_SIZE);
            if (voxyVersion != tile.voxy) {
                tile.voxy = voxyVersion;
                tile.refresh.changed(frame);
            }
            var revision = new Revision(tile.near, voxyVersion);
            if (revision.equals(tile.drawn)) {
                reused++;
            } else if (!tile.pending && (tile.drawn == null || tile.refresh.due(frame))
                    && PortalFrameBudget.FRAME.run(PortalFrameBudget.Work.SHADOW,
                        () -> draw(tile, cache, voxy, gameFrame, stack, visible, revision))) {
                tile.refresh.submitted();
                cursor = (tile.index + 1) % tiles.length;
                PortalLoadTrace.add(PortalLoadTrace.Field.tiles, 1);
            }
            if (tile.valid() && drawMotion(tile, create.in(tile.region.world(), tile.region.anchor()), living, cache, stack, visible)) {
                motionTiles |= 1 << tile.index;
            }
        }
        if (PROBE && frame % 60 == 0) {
            LogUtils.getLogger().info("Optics shadow probe tiles={} reused={} confirmed={} voxy={} moving={}",
                requested, reused, confirmedDraws, confirmedVoxyDraws, Integer.bitCount(motionTiles));
        }
        return new Frame(requested == 0 ? 0 : texture, motionTiles == 0 ? 0 : motionTexture, motionTiles);
    }

    private Tile allocate(Region region) {
        int candidate = -1;
        for (int i = 0; i < tiles.length; i++) {
            var tile = tiles[i];
            if (tile == null) {
                candidate = i;
                break;
            }
            if (tile.used != frame && (candidate < 0 || tile.used < tiles[candidate].used)) candidate = i;
        }
        if (candidate < 0) return null;
        var previous = tiles[candidate];
        int query = previous == null ? glGenQueries() : previous.query;
        if (previous != null) regions.remove(previous.region);
        var tile = new Tile(candidate, query, region);
        tiles[candidate] = tile;
        regions.put(region, tile);
        return tile;
    }

    private enum Visibility { PENDING, HIDDEN, VISIBLE }

    private static Visibility visibility(int query) {
        if (glGetQueryObjecti(query, GL_QUERY_RESULT_AVAILABLE) == GL_FALSE) return Visibility.PENDING;
        return glGetQueryObjecti(query, GL_QUERY_RESULT) == GL_FALSE ? Visibility.HIDDEN : Visibility.VISIBLE;
    }

    private static VisibleAperture visibleAperture(Tile tile, BlissPortalMask mask) {
        Aperture recent = null;
        for (var aperture : tile.apertures) {
            var state = visibility(aperture.query());
            if (state == Visibility.VISIBLE) return new VisibleAperture(aperture.path(), 0);
            if (state == Visibility.PENDING && recent == null && mask.recentlyVisible(aperture.path())) {
                recent = aperture;
            }
        }
        return recent == null ? null : new VisibleAperture(recent.path(), recent.query());
    }

    private void draw(Tile tile, PortalTerrainCache cache, VoxyPortalTerrain voxy, int gameFrame, MemoryStack stack,
                      VisibleAperture visible, Revision revision) {
        bindTile(tile, framebuffer);
        glBeginQuery(GL_ANY_SAMPLES_PASSED, tile.query);
        try {
            int conditionalQuery = visible.conditionalQuery();
            drawCasters(tile, cache, stack, conditionalQuery);
            if (revision.voxy() != 0) {
                if (conditionalQuery != 0) glBeginConditionalRender(conditionalQuery, GL_QUERY_WAIT);
                try {
                    if (!voxy.renderShadow(gameFrame, tile.index, cache.nearCoverage(tile.region.world()))) {
                        revision = new Revision(revision.near(), 0);
                    }
                } finally {
                    if (conditionalQuery != 0) glEndConditionalRender();
                }
            }
        } finally {
            glEndQuery(GL_ANY_SAMPLES_PASSED);
        }
        tile.submitted = revision;
        tile.pending = true;
        if (!tile.valid()) for (var aperture : tile.apertures) tile.awaiting.add(aperture.path());
    }

    private void drawCasters(Tile tile, PortalTerrainCache cache, MemoryStack stack, int conditionalQuery) {
        if (conditionalQuery != 0) glBeginConditionalRender(conditionalQuery, GL_QUERY_WAIT);
        try {
            clearAndBindCasters(tile, stack);
            glUniform1i(casterGeometry.rotating(), 0);
            glUniform4f(casterGeometry.cut(), 0, 0, 0, 1);
            var anchor = tile.region.anchor();
            for (var entry : cache.sections().entrySet()) {
                var mesh = entry.getValue().mesh();
                if (mesh == null || !entry.getKey().dimension().equals(tile.region.world())) continue;
                var section = SectionPos.of(entry.getKey().section());
                float x = (float) (section.minBlockX() - anchor.x());
                float y = (float) (section.minBlockY() - anchor.y());
                float z = (float) (section.minBlockZ() - anchor.z());
                if (!tile.frustum.testAab(x, y, z, x + 16, y + 16, z + 16)) continue;
                glUniform3f(casterGeometry.sectionOffset(), x, y, z);
                mesh.drawWithoutCamera(tile.region.camera());
            }
        } finally {
            if (conditionalQuery != 0) glEndConditionalRender();
        }
    }

    private boolean drawMotion(Tile tile, List<PortalCreateGeometry.Instance> instances, PortalLivingGeometry living,
                               PortalTerrainCache cache, MemoryStack stack, VisibleAperture visible) {
        boolean actors = living.hasActors(tile.region.world());
        if (instances.isEmpty() && !actors) return false;
        var anchor = tile.region.anchor();
        var casters = new ArrayList<MovingCaster>();
        for (var instance : instances) {
            var offset = instance.origin().subtract(anchor);
            if (instance.intersects(tile.frustum, offset)) casters.add(new MovingCaster(instance, offset));
        }
        if (casters.isEmpty() && !actors) return false;

        if (motionFramebuffer == 0) {
            PortalFrameBudget.FRAME.run(PortalFrameBudget.Work.SHADOW, () -> {
                motionTexture = createDepthTexture();
                motionFramebuffer = createDepthFramebuffer(motionTexture);
            });
            return false;
        }
        bindTile(tile, motionFramebuffer);
        int query = visible.conditionalQuery();
        if (query == 0 || visibility(query) == Visibility.VISIBLE) {
            drawMotion(tile, casters, living, cache, stack, 0);
        } else {
            // When visibility comes from the previous frame, another aperture may now own the region.
            for (var aperture : tile.apertures) {
                int current = aperture.query();
                var state = visibility(current);
                if (state != Visibility.HIDDEN) {
                    drawMotion(tile, casters, living, cache, stack, state == Visibility.PENDING ? current : 0);
                }
            }
        }
        return true;
    }

    private void drawMotion(Tile tile, List<MovingCaster> casters, PortalLivingGeometry living,
                            PortalTerrainCache cache, MemoryStack stack, int conditionalQuery) {
        if (conditionalQuery != 0) glBeginConditionalRender(conditionalQuery, GL_QUERY_WAIT);
        try {
            clearAndBindCasters(tile, stack);
            for (var caster : casters) casterGeometry.draw(caster.instance(), caster.offset());
            living.draw(tile.region.world(), tile.region.anchor(), null, tile.frustum, casterGeometry, cache, false);
        } finally {
            if (conditionalQuery != 0) glEndConditionalRender();
        }
    }

    private void clearAndBindCasters(Tile tile, MemoryStack stack) {
        glDepthFunc(GL_ALWAYS);
        glUseProgram(clearProgram);
        glBindVertexArray(clearVao);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        glDepthFunc(GL_LESS);
        glUseProgram(casterProgram);
        glUniformMatrix4fv(casterProjection, false, tile.projection.get(stack.mallocFloat(16)));
    }

    private static void bindTile(Tile tile, int framebuffer) {
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
        int x = tile.index % TILES_PER_ROW * TILE_SIZE;
        int y = tile.index / TILES_PER_ROW * TILE_SIZE;
        glViewport(x, y, TILE_SIZE, TILE_SIZE);
        glScissor(x, y, TILE_SIZE, TILE_SIZE);
    }

    private void prepare() {
        if (framebuffer != 0) return;
        texture = createDepthTexture();
        framebuffer = createDepthFramebuffer(texture);
    }

    void warmup() {
        if (casterProgram != 0) return;
        clearProgram = BlissPortalMask.link("terrain_depth.vert", "shadow_clear.frag");
        clearVao = glGenVertexArrays();
        casterProgram = BlissPortalMask.link("terrain.vert", "shadow_caster.frag");
        casterProjection = glGetUniformLocation(casterProgram, "destinationProjection");
        casterGeometry = PortalCreateGeometry.Program.of(casterProgram);
        glUseProgram(casterProgram);
        glUniform1i(glGetUniformLocation(casterProgram, "blockAtlas"), 0);
        glUniform1f(glGetUniformLocation(casterProgram, "renderScale"), 1.0F);
    }

    private static int createDepthTexture() {
        int size = TILES_PER_ROW * TILE_SIZE;
        int texture = glCreateTextures(GL_TEXTURE_2D);
        glTextureStorage2D(texture, 1, GL_DEPTH_COMPONENT32F, size, size);
        glTextureParameteri(texture, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTextureParameteri(texture, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        return texture;
    }

    private static int createDepthFramebuffer(int texture) {
        int framebuffer = glCreateFramebuffers();
        glNamedFramebufferTexture(framebuffer, GL_DEPTH_ATTACHMENT, texture, 0);
        glNamedFramebufferDrawBuffer(framebuffer, GL_NONE);
        glNamedFramebufferReadBuffer(framebuffer, GL_NONE);
        if (glCheckNamedFramebufferStatus(framebuffer, GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
            glDeleteFramebuffers(framebuffer);
            throw new IllegalStateException("Incomplete Optics shadow atlas framebuffer");
        }
        return framebuffer;
    }

    private static int cell(double coordinate) {
        return (int) Math.floor(coordinate / CELL_BLOCKS);
    }

    void resetTiles() {
        for (int i = 0; i < tiles.length; i++) {
            if (tiles[i] != null) glDeleteQueries(tiles[i].query);
            tiles[i] = null;
        }
        regions.clear();
    }

    @Override
    public void close() {
        resetTiles();
        glDeleteVertexArrays(clearVao);
        glDeleteProgram(clearProgram);
        glDeleteProgram(casterProgram);
        glDeleteFramebuffers(framebuffer);
        glDeleteTextures(texture);
        glDeleteFramebuffers(motionFramebuffer);
        glDeleteTextures(motionTexture);
        motionFramebuffer = motionTexture = 0;
        clearVao = clearProgram = casterProgram = framebuffer = texture = 0;
    }

    record Sample(Tile source, Matrix4fc fromSource) {
        int tile() { return source.valid() ? source.index + 1 : 0; }
    }

    record Frame(int terrain, int motion, int motionTiles) {}

    private record MovingCaster(PortalCreateGeometry.Instance instance, Vec3d offset) {}

    private record Aperture(UUID path, int query) {}

    // Used only inside one tile render. Zero means the aperture query already passed.
    private record VisibleAperture(UUID path, int conditionalQuery) {}

    private record Revision(long near, long voxy) {}

    private record Region(ResourceLocation world, int x, int y, int z, int azimuth, int elevation, BlockPos camera) {
        Vec3d anchor() {
            return new Vec3d((x + 0.5) * CELL_BLOCKS, (y + 0.5) * CELL_BLOCKS, (z + 0.5) * CELL_BLOCKS);
        }

        Matrix4f projection() {
            double h = Math.cos(elevation * SUN_STEP);
            var ray = new Vector3f((float) (-h * Math.cos(azimuth * SUN_STEP)), (float) -Math.sin(elevation * SUN_STEP),
                (float) (-h * Math.sin(azimuth * SUN_STEP)));
            return new Matrix4f().ortho(-HALF_WIDTH, HALF_WIDTH, -HALF_WIDTH, HALF_WIDTH, -HALF_DEPTH, HALF_DEPTH)
                .lookAlong(ray, Math.abs(ray.z) < 0.9F ? new Vector3f(0, 0, 1) : new Vector3f(1, 0, 0));
        }
    }

    private static final class Tile {
        final int index;
        final int query;
        final Region region;
        final Matrix4f projection;
        final FrustumIntersection frustum;
        final ArrayList<Aperture> apertures = new ArrayList<>();
        final PortalShadowRefresh refresh = new PortalShadowRefresh();
        final ArrayList<UUID> awaiting = new ArrayList<>();
        long used, near, voxy, invalidBefore;
        Revision drawn;
        Revision submitted;
        boolean pending;

        boolean valid() { return drawn != null && drawn.near() >= invalidBefore; }

        Tile(int index, int query, Region region) {
            this.index = index;
            this.query = query;
            this.region = region;
            this.projection = region.projection();
            this.frustum = new FrustumIntersection(projection);
        }
    }
}
