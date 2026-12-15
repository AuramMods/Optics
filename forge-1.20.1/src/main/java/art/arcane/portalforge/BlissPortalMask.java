package art.arcane.portalforge;

import art.arcane.optics.aperture.AperturePolygon.ClipVertex;
import art.arcane.optics.aperture.ProjectedAperture;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.render.PortalSampling;
import art.arcane.portalforge.api.PortalRenderStyle;
import art.arcane.portalforge.api.PortalOutline;
import art.arcane.optics.shape.ShapeDescriptor;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Matrix3f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import static org.lwjgl.opengl.GL33C.*;
import static org.lwjgl.opengl.GL45C.*;

/** The nearest visible aperture in the main view at each internal render pixel. Zero is the local scene. */
public final class BlissPortalMask implements AutoCloseable {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final boolean READBACK_PROBE = Boolean.getBoolean("optics.portal.maskProbe");
    private static final int NESTED_VIEWS_PER_LAYER = 192;
    // Clip-space jitter uses the sample pattern in AuramBliss's TAA_jitter.glsl.
    private static final int[] TAA_X = {1, -1, 5, -3, -5, -7, 3, 7};
    private static final int[] TAA_Y = {-3, 3, 1, -5, 5, -1, 7, 7};
    private static final int QUERY_FRAMES = 3;
    private static final Set<BlockPos> PROJECTED_RIFTS = new java.util.HashSet<>();

    private int program;
    private int vao;
    private int framebuffer;
    private int spareFramebuffer;
    private int owners;
    private int spareOwners;
    private int entryDepth;
    private int shimmerFramebuffer, shimmerDepth, shimmer, shimmerIdleFrames;
    private boolean drewShimmer;
    private boolean maskDrawn;
    private int width;
    private int height;
    private Uniforms uniforms;
    private boolean failed;
    private final ArrayList<View> visibleCandidates = new ArrayList<>();
    private final ArrayList<Integer> queries = new ArrayList<>();
    private final ArrayList<PendingVisibility> pendingVisibility = new ArrayList<>();
    private final Map<UUID, Visibility> visibility = new HashMap<>();
    private final Set<UUID> heldDescendants = new java.util.HashSet<>();
    private long queryFrame;
    private double internalPixelCount;
    private final Map<UUID, AreaHistory> areas = new HashMap<>();
    private record AreaHistory(double fraction, long frame) {}

    private final PortalShapeTextures shapes = new PortalShapeTextures();
    private final PortalMaskTextures masks = new PortalMaskTextures();
    private final PortalCoverageTiles tiles = new PortalCoverageTiles();
    private int tileLayout;
    private int parentDepthClip;
    private final PortalHulls hulls = new PortalHulls();
    private final PortalFrameCache frames;
    private int probeFrames;
    private int nextView;
    private int maxContextRows;
    private int maxNestedProjections;
    private int layerDepth;
    private int layerEnd;
    private ChildTargets children;
    private int childProgram;

    public BlissPortalMask(BlissPortalLighting lighting) {
        frames = lighting.cache;
    }

    public int shimmerTexture() {
        return drewShimmer ? shimmer : 0;
    }

    public void beginRiftFrame(BlissPortalTerrain terrain) {
        PROJECTED_RIFTS.clear();
        var level = Minecraft.getInstance().level;
        if (failed || terrain == null || level == null) return;
        for (var root : ClientPortalViews.roots(level.dimension().location())) {
            if (!root.inactive() && DimensionalRifts.isView(root) && terrain.ready(root)) PROJECTED_RIFTS.add(root.source().opening().origin());
        }
    }

    public static boolean projectsRift(BlockEntity rift) {
        return PROJECTED_RIFTS.contains(rift.getBlockPos()) && rift.getLevel() == Minecraft.getInstance().level;
    }

    public boolean pending() {
        drewShimmer = false;
        if (shimmer != 0 && ++shimmerIdleFrames >= 120) releaseShimmer();
        var level = Minecraft.getInstance().level;
        if (!failed && level != null && !ClientPortalViews.roots(level.dimension().location()).isEmpty()) {
            return true;
        }
        visibleCandidates.clear();
        pendingVisibility.clear();
        heldDescendants.clear();
        visibility.clear();
        areas.clear();
        return false;
    }

    public void draw(Matrix4fc view, Matrix4fc projection, int localDepth, int width, int height,
                     float scale, int jitterFrame, float time, BlissPortalTerrain terrain) {
        var game = Minecraft.getInstance();
        long maskStart = PortalLoadTrace.start();
        collectVisibility();
        internalPixelCount = (double) width * height * scale * scale;
        hulls.collect();
        visibleCandidates.clear();
        nextView = PortalViews.MAX_ROOTS + 1;
        if (game.level == null || failed) {
            return;
        }
        var roots = ClientPortalViews.roots(game.level.dimension().location());
        if (roots.isEmpty()) {
            ClientPortalViews.cameraDemand(game.level.dimension().location(),Set.of());
            return;
        }
        if (maxContextRows == 0) maxContextRows = glGetInteger(GL_MAX_TEXTURE_SIZE);
        int nesting = OpticsPortals.MAX_NESTED_PROJECTIONS.get();
        if (children != null && nesting < maxNestedProjections) {
            children.close();
            children = null;
        }
        maxNestedProjections = nesting;
        layerDepth = 0;
        var viewProjection = new Matrix4f(projection).mul(view);
        var frustum = new FrustumIntersection(viewProjection);
        Vec3 eye = game.gameRenderer.getMainCamera().getPosition();
        List<View> apertures = new ArrayList<>(roots.size());
        List<View> disconnected = new ArrayList<>();
        View firstDraw = null;
        float jitterX = jitterX(jitterFrame, width);
        float jitterY = jitterY(jitterFrame, height);
        var cameraRoots = new java.util.LinkedHashSet<UUID>();
        for (int i = 0; i < roots.size(); i++) {
            var root = WorkshopCarryClient.present(PortalStyleScreen.previewOpening(roots.get(i)));
            if (!root.source().opening().dimension().equals(game.level.dimension().location())) continue;
            Aperture aperture = Aperture.of(root, eye, i + 1);
            if (aperture.intersects(frustum)) {
                var projected = aperture.project(viewProjection, width, height, scale, jitterX, jitterY, ProjectedAperture.VIEWPORT);
                var bounds = projected.bounds();
                if (bounds.width() > 0 && bounds.height() > 0) {
                    if (!root.inactive()) {
                        cameraRoots.add(root.source().id());
                        terrain.request(root, true);
                    }
                    if (root.inactive() || (DimensionalRifts.isView(root) && !PROJECTED_RIFTS.contains(root.source().opening().origin()))
                            || !terrain.ready(root)) {
                        if (root.workshop() != null)
                            disconnected.add(View.disconnected(root, eye, projected, bounds, null, null));
                        else if (!maskDrawn && firstDraw == null && !root.inactive() && aperture.volume() == null
                                && prepared(width, height))
                            firstDraw = View.disconnected(root, eye, projected, bounds, null, null);
                        continue;
                    }
                    var path = Path.enter(null, root, eye);
                    var quality = quality(root, path, aperture, projected, PortalSampling.NATIVE);
                    if (root.faceted()) {
                        var portal = root.workshop().portal();
                        for (var facet : MirrorSurface.of(portal.blueprint())) {
                            if (nextView >= maxContextRows) break;
                            var part = new PortalViews.Root(root.source(),root.target(),root.wispy(),root.volume(),new WorkshopView(portal,facet));
                            var surface = Aperture.of(part,eye,nextView);
                            var box = surface.facetBounds(facet, portal);
                            if (!box.intersects(frustum)) continue;
                            var crop = box.project(viewProjection,width,height,scale,jitterX,jitterY,ProjectedAperture.VIEWPORT).bounds().intersect(bounds);
                            if (crop.width() <= 0 || crop.height() <= 0) continue;
                            apertures.add(new View(part,surface,crop,0,Path.enter(null,part,eye),null,0,
                                projected.footprint(),quality,null,projected.volumeToPixel()));
                            nextView++;
                        }
                    } else apertures.add(new View(root, aperture, bounds, 0, path, null, 0, projected.footprint(), quality, projected.uvToPixel(), projected.volumeToPixel()));
                }
            }
        }
        ClientPortalViews.cameraDemand(game.level.dimension().location(),cameraRoots);
        PortalLoadTrace.add(PortalLoadTrace.Field.demand, cameraRoots.size());
        PortalLoadTrace.add(PortalLoadTrace.Field.views, apertures.size());

        boolean cold = !prepared(width, height) || jitterFrame >= 0 && spareOwners == 0;
        boolean loading = apertures.isEmpty() && disconnected.isEmpty();
        if (loading && firstDraw == null && (!cold || cameraRoots.isEmpty())) {
            return;
        }
        boolean prime = loading && !cold;
        if (prime && !PortalFrameBudget.FRAME.take(PortalFrameBudget.Work.MASK, 0)) return;

        try (MemoryStack stack = MemoryStack.stackPush()) {
            var viewport = stack.mallocInt(4);
            var colorMask = stack.malloc(4);
            glGetIntegerv(GL_VIEWPORT, viewport);
            glGetBooleani_v(GL_COLOR_WRITEMASK, 0, colorMask);
            int previousDraw = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
            int previousRead = glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
            int previousVao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
            int previousProgram = glGetInteger(GL_CURRENT_PROGRAM);
            int previousUnpackBuffer = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
            int activeTexture = glGetInteger(GL_ACTIVE_TEXTURE);
            int depthFunc = glGetInteger(GL_DEPTH_FUNC);
            boolean depthMask = glGetBoolean(GL_DEPTH_WRITEMASK);
            boolean depthTest = glIsEnabled(GL_DEPTH_TEST);
            boolean scissor = glIsEnabled(GL_SCISSOR_TEST);
            boolean blend = glIsEnabledi(GL_BLEND, 0);
            boolean cull = glIsEnabled(GL_CULL_FACE);
            boolean stencil = glIsEnabled(GL_STENCIL_TEST);
            glActiveTexture(GL_TEXTURE4);
            int previousMaskTexture = glGetInteger(GL_TEXTURE_BINDING_2D);
            int previousMaskSampler = glGetInteger(GL_SAMPLER_BINDING);
            glActiveTexture(GL_TEXTURE3);
            int previousShapeTexture = glGetInteger(GL_TEXTURE_BINDING_2D);
            int previousShapeSampler = glGetInteger(GL_SAMPLER_BINDING);
            glActiveTexture(GL_TEXTURE0);
            int previousTexture = glGetInteger(GL_TEXTURE_BINDING_2D);
            int previousSampler = glGetInteger(GL_SAMPLER_BINDING);
            try {
                long targetStart = PortalLoadTrace.start();
                if (cold && !PortalFrameBudget.FRAME.run(PortalFrameBudget.Work.MASK,
                    () -> prepare(width, height, jitterFrame >= 0))) return;
                PortalLoadTrace.elapsed(PortalLoadTrace.Field.targetsNs, targetStart);
                if (loading && !prime) return;
                if (jitterFrame >= 0) {
                    int next = spareOwners;
                    spareOwners = owners;
                    owners = next;
                    next = spareFramebuffer;
                    spareFramebuffer = framebuffer;
                    framebuffer = next;
                }
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
                glViewport(0, 0, width, height);
                glDisable(GL_SCISSOR_TEST);
                glDisablei(GL_BLEND, 0);
                glDisable(GL_CULL_FACE);
                glDisable(GL_STENCIL_TEST);
                glEnable(GL_DEPTH_TEST);
                glDepthFunc(GL_LESS);
                glDepthMask(true);
                glColorMaski(0, true, true, true, true);
                glClearBufferuiv(GL_COLOR, 0, stack.ints(0, 0, 0, 0));
                glClearBufferfv(GL_DEPTH, 0, stack.floats(1.0F));
                glBindVertexArray(vao);
                glBindSampler(0, 0);
                glBindSampler(3, 0);
                glBindSampler(4, 0);
                glBindTexture(GL_TEXTURE_2D, localDepth);
                glUseProgram(program);
                glUniform1ui(uniforms.parentView(), 0);
                glUniform1i(uniforms.lodStamp(), 0);
                glUniformMatrix4fv(uniforms.viewProjection(), false, viewProjection.get(stack.mallocFloat(16)));
                glUniform1f(uniforms.scale(), scale);
                glUniform2f(uniforms.jitter(), jitterX, jitterY);
                maskDrawn = true;
                if (prime) {
                    glUniform3i(tileLayout, 0, 0, 0);
                    drawCandidate(firstDraw);
                    return;
                }
                View sole = apertures.size() == 1 ? apertures.get(0) : null;
                int classes = sole == null ? 0 : classify(sole, viewProjection, stack);
                glUseProgram(program);
                if (classes == 0) {
                    glUniform3i(tileLayout, 0, 0, 0);
                    for (View candidate : apertures) {
                        if (candidate.aperture().volume() == null) drawCandidate(candidate);
                    }
                } else {
                    glActiveTexture(GL_TEXTURE5);
                    int oldTexture = glGetInteger(GL_TEXTURE_BINDING_2D);
                    int oldSampler = glGetInteger(GL_SAMPLER_BINDING);
                    try {
                        glBindTexture(GL_TEXTURE_2D, classes);
                        glBindSampler(5, 0);
                        glUniform3i(tileLayout, sole.bounds().x(), sole.bounds().y(), PortalCoverageTiles.EDGE);
                        drawCandidate(sole);
                        if (TILE_CHECK && queryFrame % 40 == 0) checkTiles(sole, stack);
                    } finally {
                        glUniform3i(tileLayout, 0, 0, 0);
                        glBindTexture(GL_TEXTURE_2D, oldTexture);
                        glBindSampler(5, oldSampler);
                        glActiveTexture(GL_TEXTURE0);
                    }
                }
                drawHulls(apertures, viewProjection, scale, jitterX, jitterY, time, null, null, 0, false);
                drawShimmer(disconnected, framebuffer, viewProjection, scale, jitterX, jitterY, time, null, null, 0, false);
                if (READBACK_PROBE && probeFrames++ % 60 == 0) {
                    inspectMask(width, height);
                }
            } finally {
                glBindTexture(GL_TEXTURE_2D, previousTexture);
                glBindSampler(0, previousSampler);
                glBindTextureUnit(4, previousMaskTexture);
                glBindSampler(4, previousMaskSampler);
                glBindTextureUnit(3, previousShapeTexture);
                glBindSampler(3, previousShapeSampler);
                glActiveTexture(activeTexture);
                glUseProgram(previousProgram);
                glBindVertexArray(previousVao);
                glBindBuffer(GL_PIXEL_UNPACK_BUFFER, previousUnpackBuffer);
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER, previousDraw);
                glBindFramebuffer(GL_READ_FRAMEBUFFER, previousRead);
                glViewport(viewport.get(0), viewport.get(1), viewport.get(2), viewport.get(3));
                glColorMaski(0, colorMask.get(0) != 0, colorMask.get(1) != 0, colorMask.get(2) != 0, colorMask.get(3) != 0);
                glDepthMask(depthMask);
                glDepthFunc(depthFunc);
                enable(GL_DEPTH_TEST, depthTest);
                enable(GL_SCISSOR_TEST, scissor);
                if (blend) {
                    glEnablei(GL_BLEND, 0);
                }
                enable(GL_CULL_FACE, cull);
                enable(GL_STENCIL_TEST, stencil);
            }
        } catch (IllegalStateException failure) {
            failed = true;
            close();
            LOGGER.error("Could not render the AuramBliss portal aperture mask", failure);
        } finally {
            if (prime) PortalFrameBudget.FRAME.finish();
            PortalLoadTrace.elapsed(PortalLoadTrace.Field.maskNs, maskStart);
        }
    }

    private PortalSampling quality(PortalViews.Root root, Path path, Aperture aperture, Projection projection, PortalSampling parent) {
        var source = root.source().id();
        var style = PortalStyleScreen.preview(source, ClientPortalViews.style(source));
        var previous = areas.get(path.key());
        double geometric = projection.footprint().coverage();
        var feedback = visibility.get(path.key());
        double visible = geometric;
        if (feedback != null && feedback.visible() && feedback.geometric() > 0
            && geometric < feedback.geometric() * 1.15 && geometric > feedback.geometric() * 0.85) {
            visible = geometric * Math.min(1, feedback.coverage() / feedback.geometric());
        }
        double coverage = PortalSampling.stableCoverage(visible, previous == null ? 0 : previous.fraction());
        areas.put(path.key(), new AreaHistory(coverage, queryFrame));
        var adaptive = style.qualityCurve().at(coverage);
        double density = style.sampling() instanceof PortalRenderStyle.Density fixed ? fixed.scale() : adaptive.density();
        if (style.sampling() instanceof PortalRenderStyle.Grid grid) {
            if (projection.uvToPixel() != null) density = gridDensity(grid, projection.uvToPixel(), false);
            else {
                // A hull's faces share one capture. Use the projected hull extent to size that capture.
                var b = projection.bounds();
                density = Math.min(1, Math.max((double) grid.columns() / Math.max(1, b.width()),
                    (double) grid.rows() / Math.max(1, b.height())));
            }
        }
        double ratio = style.cadence() instanceof PortalRenderStyle.FrameRatio fixed ? fixed.ratio()
            : style.cadence() == PortalRenderStyle.Rate.COVERAGE ? adaptive.ratio() : 1;
        double hz = style.cadence() instanceof PortalRenderStyle.MaxFps cap ? cap.hz() : Double.POSITIVE_INFINITY;
        double blur = style.sampling() == PortalRenderStyle.Automatic.COVERAGE ? adaptive.blur() : 0;
        var grazing = style.qualityCurve().grazing();
        if ((aperture.volume() == null || root.workshop()!=null) && (grazing.density() < 1 || grazing.cadence() < 1)) {
            double weight = grazing.weight(aperture.incidenceDegrees());
            density *= 1 + weight * (grazing.density() - 1);
            double cadenceFactor = 1 + weight * (grazing.cadence() - 1);
            if (Double.isFinite(hz)) hz *= cadenceFactor;
            else ratio *= cadenceFactor;
        }
        return new PortalSampling(density, ratio, hz, blur).within(parent);
    }

    static double gridDensity(PortalRenderStyle.Grid grid, Matrix3f m, boolean descendant) {
        var center = m.transform(new Vector3f(0.5f, 0.5f, 1));
        if (center.z <= 0.001f) return 1;
        double x = center.x / center.z, y = center.y / center.z;
        double pixelsPerU = Math.hypot(m.m00() - x * m.m02(), m.m01() - y * m.m02()) / center.z;
        double pixelsPerV = Math.hypot(m.m10() - x * m.m12(), m.m11() - y * m.m12()) / center.z;
        double linearU = grid.columns() / pixelsPerU, linearV = grid.rows() / pixelsPerV;
        // Keep both axes of the authored image. The coarser axis bounds an isotropically rendered child.
        return Math.min(1, descendant ? Math.min(linearU, linearV) : Math.max(linearU, linearV));
    }

    boolean recentlyVisible(UUID path) {
        var last = visibility.get(path);
        return last != null && last.visible();
    }

    double qualityCoverage(View view) {
        var area = areas.get(view.path().key());
        return area == null ? view.footprint().coverage() : area.fraction();
    }

    void retainDescendant(UUID path) { heldDescendants.add(path); }

    private void collectVisibility() {
        queryFrame++;
        areas.entrySet().removeIf(e -> queryFrame - e.getValue().frame() > QUERY_FRAMES && !heldDescendants.contains(e.getKey()));
        var iterator = pendingVisibility.iterator();
        while (iterator.hasNext()) {
            var pending = iterator.next();
            if (glGetQueryObjecti(pending.query(), GL_QUERY_RESULT_AVAILABLE) != GL_FALSE) {
                var previous = visibility.get(pending.path());
                if (previous == null || previous.frame() < pending.frame()) {
                    int samples = glGetQueryObjectui(pending.query(), GL_QUERY_RESULT);
                    visibility.put(pending.path(), new Visibility(pending.frame(), samples != 0,
                        Integer.toUnsignedLong(samples) / pending.viewportPixels(), pending.geometric()));
                }
                iterator.remove();
            } else if (queryFrame - pending.frame() >= QUERY_FRAMES) {
                iterator.remove();
            }
        }
        visibility.entrySet().removeIf(e -> queryFrame - e.getValue().frame() > QUERY_FRAMES && !heldDescendants.contains(e.getKey()));
        heldDescendants.clear();
    }

    public int texture() {
        return visibleCandidates.isEmpty() ? 0 : owners;
    }

    boolean ownsTexture(int texture) {
        return program != 0 && texture != 0 && (texture == owners || texture == spareOwners);
    }

    int surfaceDepth(View view) {
        return view.parentScene() == null ? entryDepth : children.surfaces.get(view.path().depth());
    }

    int entryDepth() {
        return entryDepth;
    }

    int childSurfaceDepth(View view) {
        return children == null ? 0 : children.surfaces.getOrDefault(view.path().depth() + 1, 0);
    }

    List<View> views() {
        return visibleCandidates;
    }

    View probeViewAt(int x, int y, MemoryStack stack) {
        glBindFramebuffer(GL_READ_FRAMEBUFFER, framebuffer);
        var owner = stack.mallocInt(1);
        glReadPixels(x, y, 1, 1, GL_RED_INTEGER, GL_UNSIGNED_INT, owner);
        int id = owner.get(0);
        return visibleCandidates.stream().filter(view -> view.id() == id).findFirst().orElse(null);
    }

    void refine(View parent, BlissPortalTerrain.Destination path, int nearDepth, int farDistance, int stamp,
                float scale, float jitterX, float jitterY, float time, Set<UUID> demand, Set<UUID> requested,
                Predicate<PortalViews.Root> ready) {
        // The outer view has depth one, so opening a child consumes nested level parent.depth.
        int depth = parent.path().depth();
        if (depth > maxNestedProjections || !recentlyVisible(parent.path().key())) return;
        // Views are consumed breadth first. Limit crowded layers without cutting off a long single path.
        if (depth != layerDepth) {
            layerDepth = depth;
            layerEnd = Math.min(maxContextRows, nextView + NESTED_VIEWS_PER_LAYER);
        }
        var exit = parent.root().target();
        var links = ClientPortalViews.links(exit.opening().dimension());
        if (links.isEmpty() || nextView >= layerEnd) return;
        var frustum = new FrustumIntersection(path.projection());
        Vec3 eye = new Vec3(path.eye().x(), path.eye().y(), path.eye().z());
        PortalSampling childCeiling = parent.quality();
        var parentId = parent.root().source().id();
        var parentStyle = PortalStyleScreen.preview(parentId, ClientPortalViews.style(parentId));
        if (parentStyle.sampling() instanceof PortalRenderStyle.Grid grid && parent.uvToPixel() != null) {
            childCeiling = new PortalSampling(gridDensity(grid, parent.uvToPixel(), true), 1,
                Double.POSITIVE_INFINITY, 0).within(childCeiling);
        }
        List<View> pending = new ArrayList<>();
        List<View> disconnected = new ArrayList<>();
        for (var published : links) {
            var link = WorkshopCarryClient.present(published);
            if (nextView >= layerEnd) break;
            UUID source = link.source().id();
            if (!link.source().opening().dimension().equals(exit.opening().dimension()) || source.equals(exit.id())
                || !PortalViews.nearExit(exit.opening(), link.source().opening())) continue;
            var aperture = Aperture.of(link, eye, nextView);
            double clipDistance = path.eye().subtract(path.exit()).dot(path.clipNormal());
            if (!aperture.intersects(frustum) || aperture.behindExit(path.clipNormal(), clipDistance)) continue;
            var projected = aperture.project(path.projection(), width, height, scale, jitterX, jitterY, parent.footprint());
            var bounds = projected.bounds().intersect(parent.bounds());
            if (bounds.width() <= 0 || bounds.height() <= 0) continue;
            if (demand.size() >= PortalGraph.MAX_DEMAND && !demand.contains(source)) continue;
            demand.add(source);
            requested.add(source);
            if (link.inactive() || !ready.test(link)) {
                if (link.workshop() != null)
                    disconnected.add(View.disconnected(link, eye, projected, bounds, parent, path));
                continue;
            }
            var step = Path.enter(parent.path(), link, eye);
            var sampling = quality(link, step, aperture, projected, childCeiling);
            if (link.faceted()) {
                var portal = link.workshop().portal();
                for (var facet : MirrorSurface.of(portal.blueprint())) {
                    if (nextView >= layerEnd) break;
                    var part = new PortalViews.Root(link.source(), link.target(), link.wispy(), link.volume(), new WorkshopView(portal, facet));
                    var surface = Aperture.of(part, eye, nextView);
                    var box = surface.facetBounds(facet, portal);
                    if (!box.intersects(frustum) || box.behindExit(path.clipNormal(), clipDistance)) continue;
                    var crop = box.project(path.projection(), width, height, scale, jitterX, jitterY, parent.footprint()).bounds().intersect(bounds);
                    if (crop.width() <= 0 || crop.height() <= 0) continue;
                    pending.add(new View(part, surface, crop, 0, Path.enter(parent.path(), part, eye), path, parent.id(),
                        projected.footprint(), sampling, null, projected.volumeToPixel()));
                    nextView++;
                }
            } else {
                pending.add(new View(link, aperture, bounds, 0, step, path, parent.id(), projected.footprint(),
                    sampling, projected.uvToPixel(), projected.volumeToPixel()));
                nextView++;
            }
        }
        if (pending.isEmpty() && disconnected.isEmpty()) return;
        resolveChildren(parent, path, pending, disconnected, nearDepth, farDistance, stamp, scale, jitterX, jitterY, time);
    }

    private void resolveChildren(View parent, BlissPortalTerrain.Destination path, List<View> pending, List<View> disconnected, int nearDepth,
                                 int farDistance, int stamp, float scale, float jitterX, float jitterY, float time) {
        int previousFramebuffer = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        int activeTexture = glGetInteger(GL_ACTIVE_TEXTURE);
        try (var stack = MemoryStack.stackPush()) {
            var textures = stack.mallocInt(7);
            var samplers = stack.mallocInt(7);
            for (int i = 0; i < 7; i++) {
                glActiveTexture(GL_TEXTURE0 + i);
                textures.put(i, glGetInteger(GL_TEXTURE_BINDING_2D));
                samplers.put(i, glGetInteger(GL_SAMPLER_BINDING));
                glBindSampler(i, 0);
            }
            try {
                if (children == null && !PortalFrameBudget.FRAME.run(PortalFrameBudget.Work.CHILD,
                    () -> children = new ChildTargets(width, height, childProgram))) return;
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER, children.mask);
                var bounds = parent.bounds();
                glScissor(bounds.x(), bounds.y(), bounds.width(), bounds.height());
                glDepthFunc(GL_LESS);
                glClearBufferuiv(GL_COLOR, 0, stack.ints(0, 0, 0, 0));
                glClearBufferfv(GL_DEPTH, 0, stack.floats(1));
                glBindTextureUnit(0, nearDepth);
                glBindTextureUnit(1, owners);
                glBindTextureUnit(2, farDistance);
                glBindVertexArray(vao);
                glUseProgram(program);
                glUniform1ui(uniforms.parentView(), parent.id());
                glUniform1i(uniforms.lodStamp(), farDistance == 0 ? 0 : stamp);
                var normal = path.clipNormal();
                glUniform4f(uniforms.exitPlane(), (float) normal.x(), (float) normal.y(), (float) normal.z(),
                    (float) path.eye().subtract(path.exit()).dot(normal));
                glUniformMatrix4fv(uniforms.viewProjection(), false, path.projection().get(stack.mallocFloat(16)));
                glUniform1f(uniforms.scale(), scale);
                glUniform2f(uniforms.jitter(), jitterX, jitterY);
                int parentSurface = path.depthClip() ? surfaceDepth(parent) : 0;
                glBindTextureUnit(6, parentSurface);
                glUniform1i(parentDepthClip, parentSurface == 0 ? 0 : 1);
                for (var candidate : pending) {
                    if (candidate.root().volume() == null) drawCandidate(candidate);
                }
                int visibleStamp = farDistance == 0 ? 0 : stamp;
                boolean hullsBound = drawHulls(pending, path.projection(), scale, jitterX, jitterY, time,
                    parent, path, visibleStamp, parentSurface != 0);
                drawShimmer(disconnected, children.mask, path.projection(), scale, jitterX, jitterY, time,
                    parent, path, visibleStamp, parentSurface != 0);
                if (pending.isEmpty()) return;
                glBindVertexArray(vao);

                // Only winning child pixels change owner. Keep the original entry plane for source translucency.
                glDisable(GL_DEPTH_TEST);
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER, children.resolve(owners, farDistance, hullsBound ? parent.path().depth() + 1 : 0, width, height));
                glBindTextureUnit(0, children.owners);
                glBindTextureUnit(1, children.depth);
                glUseProgram(children.program);
                glDrawArrays(GL_TRIANGLES, 0, 3);
                glEnable(GL_DEPTH_TEST);
            } finally {
                for (int i = 0; i < 7; i++) {
                    glActiveTexture(GL_TEXTURE0 + i);
                    glBindTexture(GL_TEXTURE_2D, textures.get(i));
                    glBindSampler(i, samplers.get(i));
                }
                glActiveTexture(activeTexture);
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER, previousFramebuffer);
            }
        }
    }

    /** Use the same outline and depth tests as a projection, but write only the surface overlay. */
    private void drawShimmer(List<View> surfaces, int mask, Matrix4fc projection,
                             float scale, float jitterX, float jitterY, float time, View parent,
                             BlissPortalTerrain.Destination scene, int stamp, boolean depthClip) {
        if (surfaces.isEmpty()) return;
        if (shimmer == 0) {
            shimmer = ChildTargets.texture(GL_RG32UI, width, height);
            shimmerDepth = glCreateRenderbuffers();
            glNamedRenderbufferStorage(shimmerDepth, GL_DEPTH_COMPONENT32F, width, height);
            shimmerFramebuffer = glCreateFramebuffers();
            glNamedFramebufferTexture(shimmerFramebuffer, GL_COLOR_ATTACHMENT0, shimmer, 0);
            glNamedFramebufferRenderbuffer(shimmerFramebuffer, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, shimmerDepth);
        }
        shimmerIdleFrames = 0;
        // Start with the nearest active opening. Each nearer film can then depth-test and write
        // against other disconnected faces without disturbing the actual entrance depth.
        glBlitNamedFramebuffer(mask, shimmerFramebuffer, 0, 0, width, height, 0, 0, width, height,
            GL_DEPTH_BUFFER_BIT, GL_NEAREST);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, shimmerFramebuffer);
        if (!drewShimmer) {
            boolean scissor = glIsEnabled(GL_SCISSOR_TEST);
            if (scissor) glDisable(GL_SCISSOR_TEST);
            glClearBufferuiv(GL_COLOR, 0, new int[4]);
            if (scissor) glEnable(GL_SCISSOR_TEST);
            drewShimmer = true;
        }
        try {
            glUseProgram(program);
            glUniform3i(tileLayout, 0, 0, 0);
            glBindVertexArray(vao);
            for (var surface : surfaces) if (surface.root().volume() == null) drawCandidate(surface);
            drawHulls(surfaces, projection, scale, jitterX, jitterY, time, parent, scene, stamp, depthClip);
        } finally {
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, mask);
        }
    }

    private boolean drawHulls(List<View> candidates, Matrix4fc projection, float scale, float jitterX, float jitterY,
                              float time, View parent, BlissPortalTerrain.Destination scene, int stamp, boolean depthClip) {
        boolean bound = false;
        for (var candidate : candidates) {
            if (candidate.root().volume() == null) continue;
            if (!bound) {
                hulls.begin(projection, scale, jitterX, jitterY, time);
                if (parent != null) hulls.parent(parent.id(), scene, stamp, depthClip);
                bound = true;
            }
            drawCandidate(candidate);
        }
        return bound;
    }

    private int classify(View view, Matrix4fc projection, MemoryStack stack) {
        var a = view.aperture();
        var matrix = view.uvToPixel();
        if (matrix == null || view.root().workshop() != null || !a.shape().isFull() || view.root().source().host() != null
            || Math.abs(matrix.determinant()) < 1e-5f) return 0;
        var source = view.root().source().id();
        var outline = PortalStyleScreen.preview(source, ClientPortalViews.style(source)).outline();
        if (outline.classification() != PortalOutline.Classification.TILES
            || outline.mask() != PortalOutline.Full.INSTANCE || outline.steps().isPresent()) return 0;
        var center = projection.transform(new Vector4f(a.x, a.y, a.z, 1));
        var right = projection.transform(new Vector4f(a.tx, a.ty, a.tz, 0)).mul(2 * a.halfWidth);
        var up = projection.transform(new Vector4f(a.ux, a.uy, a.uz, 0)).mul(2 * a.halfHeight);
        if (center.w - (Math.abs(right.w) + Math.abs(up.w)) * 0.5f < 0.01f) return 0;
        var z = new Vector3f(right.z, up.z, center.z - (right.z + up.z) * 0.5f);
        return tiles.classify(view.bounds(), matrix, z, a.amplitude / (2 * a.halfWidth) + 0.0001f,
            a.amplitude / (2 * a.halfHeight) + 0.0001f, stack);
    }

    private static final boolean TILE_CHECK = Boolean.getBoolean("optics.portal.compareTiles");

    // Replay the identical raster sample, jitter, occluders and plane with the exact program branch.
    private void checkTiles(View view, MemoryStack stack) {
        var bounds = view.bounds();
        int count = Math.multiplyExact(bounds.width(), bounds.height());
        var before = MemoryUtil.memAllocInt(count);
        var after = MemoryUtil.memAllocInt(count);
        var beforeZ = MemoryUtil.memAllocFloat(count);
        var afterZ = MemoryUtil.memAllocFloat(count);
        int pack = glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING);
        int row = glGetInteger(GL_PACK_ROW_LENGTH), rows = glGetInteger(GL_PACK_SKIP_ROWS), skip = glGetInteger(GL_PACK_SKIP_PIXELS);
        int alignment = glGetInteger(GL_PACK_ALIGNMENT);
        try {
            glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
            glPixelStorei(GL_PACK_ROW_LENGTH, 0);
            glPixelStorei(GL_PACK_SKIP_ROWS, 0);
            glPixelStorei(GL_PACK_SKIP_PIXELS, 0);
            glPixelStorei(GL_PACK_ALIGNMENT, 4);
            glBindFramebuffer(GL_READ_FRAMEBUFFER, framebuffer);
            glReadPixels(bounds.x(), bounds.y(), bounds.width(), bounds.height(), GL_RED_INTEGER, GL_UNSIGNED_INT, before);
            glReadPixels(bounds.x(), bounds.y(), bounds.width(), bounds.height(), GL_DEPTH_COMPONENT, GL_FLOAT, beforeZ);
            glClearBufferuiv(GL_COLOR, 0, stack.ints(0, 0, 0, 0));
            glClearBufferfv(GL_DEPTH, 0, stack.floats(1));
            glUniform3i(tileLayout, 0, 0, 0);
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
            glReadPixels(bounds.x(), bounds.y(), bounds.width(), bounds.height(), GL_RED_INTEGER, GL_UNSIGNED_INT, after);
            glReadPixels(bounds.x(), bounds.y(), bounds.width(), bounds.height(), GL_DEPTH_COMPONENT, GL_FLOAT, afterZ);
            LOGGER.info("Optics tile comparison pixels={} ownerMismatch={} depthMismatch={} gl={}",
                count, before.mismatch(after), beforeZ.mismatch(afterZ), glGetError());
        } finally {
            glBindBuffer(GL_PIXEL_PACK_BUFFER, pack);
            glPixelStorei(GL_PACK_ROW_LENGTH, row);
            glPixelStorei(GL_PACK_SKIP_ROWS, rows);
            glPixelStorei(GL_PACK_SKIP_PIXELS, skip);
            glPixelStorei(GL_PACK_ALIGNMENT, alignment);
            MemoryUtil.memFree(before);
            MemoryUtil.memFree(after);
            MemoryUtil.memFree(beforeZ);
            MemoryUtil.memFree(afterZ);
        }
    }

    private void drawCandidate(View candidate) {
        var aperture = candidate.aperture();
        var end = candidate.root().source();
        boolean hosted = end.host() != null;
        List<PortalHostQuads.Quad> quads = List.of();
        int shape = 0;
        if (!aperture.shape().isFull()) {
            shape = shapes.texture(candidate.root(), aperture.shape(), aperture.amplitude());
            if (shape == 0) return;
            glBindTextureUnit(3, shape);
        }
        if (aperture.volume() == null) {
            var id = candidate.root().source().id();
            var outline = PortalStyleScreen.preview(id, ClientPortalViews.style(id)).outline();
            var grid = outline.steps().orElse(null);
            glUniform2f(uniforms.steps(), grid == null ? 0 : grid.columns(), grid == null ? 0 : grid.rows());
            boolean masked = outline.mask() != PortalOutline.Full.INSTANCE;
            if (hosted) {
                if (!candidate.path().front() || !masked) return;
                quads = PortalHostQuads.resolve(end, candidate.parentScene() != null, outline.mask(), masks);
                if (quads.isEmpty()) return;
            }
            glUniform1i(uniforms.hosted(), hosted ? 1 : 0);
            if (masked && !hosted) {
                if (outline.mask() instanceof PortalOutline.SpriteMasks) return;
                int texture = masks.texture(outline.mask());
                if (texture == 0) return;
                glBindTextureUnit(4, texture);
            }
            glUniform1i(uniforms.masked(), masked ? 1 : 0);
        }
        int query = 0;
        if (candidate.id() != 0) {
            int index = visibleCandidates.size() * QUERY_FRAMES + (int) (queryFrame % QUERY_FRAMES);
            while (queries.size() <= index) queries.add(glGenQueries());
            query = queries.get(index);
            glBeginQuery(GL_SAMPLES_PASSED, query);
        }
        if (aperture.volume() != null) {
            long hullStart = PortalLoadTrace.start();
            if (candidate.root().workshop() != null) {
                var plan = candidate.root().workshop().portal().blueprint();
                var pose = candidate.root().workshop().portal().pose();
                var offset = pose.worldVector(plan.localCenter());
                hulls.draw(plan, aperture.x() - (float)offset.x, aperture.y() - (float)offset.y,
                    aperture.z() - (float)offset.z, aperture.id(), candidate.root().workshop(), frames.edgeTime(candidate),
                    candidate.footprint().coverage()*internalPixelCount > 1024);
            } else hulls.draw(aperture.volume().volume(), aperture.x() - aperture.halfWidth(), aperture.y() - aperture.halfHeight(),
                aperture.z() - aperture.halfDepth(), aperture.id());
            PortalLoadTrace.elapsed(PortalLoadTrace.Field.hullNs, hullStart);
        } else {
            boolean ellipse = candidate.root().workshop() != null && candidate.root().workshop().portal().blueprint().ellipsoid() != null;
            if (aperture.amplitude() > 0 || candidate.id() == 0) glUniform1f(uniforms.time(), frames.edgeTime(candidate));
            aperture.bind(uniforms, ellipse ? -1 : shape != 0 ? 1 : 0);
            if (hosted) {
                for (var quad : quads) {
                    glBindTextureUnit(4, quad.maskTexture());
                    glUniform4fv(uniforms.hostVertices(), quad.vertices());
                    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
                }
            } else glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        }
        if (query == 0) return;
        glEndQuery(GL_SAMPLES_PASSED);
        pendingVisibility.add(new PendingVisibility(candidate.path().key(), query, queryFrame, internalPixelCount, candidate.footprint().coverage()));
        visibleCandidates.add(new View(candidate.root(), candidate.aperture(), candidate.bounds(), query, candidate.path(),
            candidate.parentScene(), candidate.parentId(), candidate.footprint(), candidate.quality(), candidate.uvToPixel(), candidate.volumeToPixel()));
    }

    static float jitterX(int frame, int width) {
        return frame < 0 ? 0.0F : TAA_X[frame] / (8.0F * width);
    }

    static float jitterY(int frame, int height) {
        return frame < 0 ? 0.0F : TAA_Y[frame] / (8.0F * height);
    }

    private void inspectMask(int width, int height) {
        int pixels = width * height;
        var values = MemoryUtil.memAllocInt(pixels);
        int previousPackBuffer = glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING);
        int rowLength = glGetInteger(GL_PACK_ROW_LENGTH);
        int skipRows = glGetInteger(GL_PACK_SKIP_ROWS);
        int skipPixels = glGetInteger(GL_PACK_SKIP_PIXELS);
        int alignment = glGetInteger(GL_PACK_ALIGNMENT);
        try {
            glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
            glPixelStorei(GL_PACK_ROW_LENGTH, 0);
            glPixelStorei(GL_PACK_SKIP_ROWS, 0);
            glPixelStorei(GL_PACK_SKIP_PIXELS, 0);
            glPixelStorei(GL_PACK_ALIGNMENT, Integer.BYTES);
            glBindFramebuffer(GL_READ_FRAMEBUFFER, framebuffer);
            glReadPixels(0, 0, width, height, GL_RED_INTEGER, GL_UNSIGNED_INT, values);
            int covered = 0;
            int hash = 1;
            for (int i = 0; i < pixels; i++) {
                int value = values.get(i);
                if (value != 0) {
                    covered++;
                    hash = 31 * hash + i * 37 + value;
                }
            }
            LOGGER.info("Optics aperture probe candidates={} covered={} hash={} gl={}",
                visibleCandidates.size(), covered, hash, glGetError());
        } finally {
            glBindBuffer(GL_PIXEL_PACK_BUFFER, previousPackBuffer);
            glPixelStorei(GL_PACK_ROW_LENGTH, rowLength);
            glPixelStorei(GL_PACK_SKIP_ROWS, skipRows);
            glPixelStorei(GL_PACK_SKIP_PIXELS, skipPixels);
            glPixelStorei(GL_PACK_ALIGNMENT, alignment);
            MemoryUtil.memFree(values);
        }
    }

    boolean prepared(int width, int height) {
        return program != 0 && width == this.width && height == this.height;
    }

    void warmup() {
        hulls.warmup();
        if (program == 0) {
            try {
                tiles.warmup();
            } catch (IllegalStateException failure) {
                tiles.close();
                LOGGER.warn("Using exact aperture rasterization without tile classification", failure);
            }
            program = link("aperture.vert", "aperture.frag");
            uniforms = new Uniforms(location("localDepth"), location("viewProjection"), location("center"),
                location("tangent"), location("up"), location("halfSize"), location("amplitude"), location("renderScale"),
                location("jitter"), location("time"), location("seed"), location("viewId"),
                location("parentView"), location("exitPlane"), location("lodStamp"), location("edgeShape"), location("outlineSteps"), location("masked"), location("hosted"), location("hostVertices[0]"));
            glUseProgram(program);
            glUniform1i(uniforms.localDepth(), 0);
            glUniform1i(location("parentOwners"), 1);
            glUniform1i(location("lodDistances"), 2);
            glUniform1i(location("shapeDistances"), 3);
            glUniform1i(location("apertureMask"), 4);
            glUniform1i(location("coverageTiles"), 5);
            tileLayout = location("tileLayout");
            parentDepthClip = location("parentDepthClip");
            glUniform1i(location("parentSurface"), 6);
            vao = glGenVertexArrays();
            framebuffer = glGenFramebuffers();
            owners = glGenTextures();
            entryDepth = glGenTextures();
            childProgram = link("resolve_child.vert", "resolve_child.frag");
        }
    }

    private void prepare(int width, int height, boolean history) {
        warmup();
        if (this.width == width && this.height == height) {
            if (history && spareOwners == 0) createSpare(width, height);
            return;
        }
        if (children != null) {
            children.close();
            children = null;
        }
        releaseShimmer();
        allocateOwners(owners, width, height);
        glDeleteFramebuffers(spareFramebuffer);
        glDeleteTextures(spareOwners);
        spareFramebuffer = spareOwners = 0;
        glBindTexture(GL_TEXTURE_2D, entryDepth);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT32F, width, height, 0, GL_DEPTH_COMPONENT, GL_FLOAT, 0L);
        attach(framebuffer, owners);
        if (history) createSpare(width, height);
        this.width = width;
        this.height = height;
        LOGGER.debug("Allocated {} × {} AuramBliss aperture mask", width, height);
    }

    private void createSpare(int width, int height) {
        spareOwners = glGenTextures();
        allocateOwners(spareOwners, width, height);
        spareFramebuffer = glGenFramebuffers();
        attach(spareFramebuffer, spareOwners);
    }

    private static void allocateOwners(int texture, int width, int height) {
        glBindTexture(GL_TEXTURE_2D, texture);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_R32UI, width, height, 0, GL_RED_INTEGER, GL_UNSIGNED_INT, 0L);
    }

    private void attach(int target, int ownerTexture) {
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, target);
        glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, ownerTexture, 0);
        glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, entryDepth, 0);
        int status = glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER);
        if (status != GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("Portal aperture framebuffer status 0x" + Integer.toHexString(status));
        }
    }

    private int location(String name) {
        return glGetUniformLocation(program, name);
    }

    private static void enable(int capability, boolean enabled) {
        if (enabled) {
            glEnable(capability);
        } else {
            glDisable(capability);
        }
    }

    private void releaseShimmer() {
        glDeleteFramebuffers(shimmerFramebuffer);
        glDeleteRenderbuffers(shimmerDepth);
        glDeleteTextures(shimmer);
        shimmerFramebuffer = shimmerDepth = shimmer = 0;
        drewShimmer = false;
    }

    @Override
    public void close() {
        releaseShimmer();
        tiles.close();
        shapes.close();
        masks.close();
        hulls.close();
        if (children != null) {
            children.close();
            children = null;
        }
        if (program != 0) {
            glDeleteTextures(entryDepth);
            glDeleteTextures(owners);
            glDeleteTextures(spareOwners);
            spareOwners = 0;
            glDeleteFramebuffers(framebuffer);
            glDeleteFramebuffers(spareFramebuffer);
            spareFramebuffer = 0;
            glDeleteVertexArrays(vao);
            glDeleteProgram(program);
            glDeleteProgram(childProgram);
            childProgram = 0;
            program = 0;
        }
        width = 0;
        height = 0;
        maskDrawn = false;
        visibleCandidates.clear();
        pendingVisibility.clear();
        heldDescendants.clear();
        visibility.clear();
        areas.clear();
        queries.forEach(query -> glDeleteQueries(query));
        queries.clear();
    }

    static int link(String vertexName, String fragmentName) {
        long start = PortalLoadTrace.start();
        PortalLoadTrace.add(PortalLoadTrace.Field.links, 1);
        int vertex = compile(GL_VERTEX_SHADER, vertexName);
        int fragment = 0;
        int program = 0;
        try {
            fragment = compile(GL_FRAGMENT_SHADER, fragmentName);
            program = glCreateProgram();
            glAttachShader(program, vertex);
            glAttachShader(program, fragment);
            glLinkProgram(program);
            if (glGetProgrami(program, GL_LINK_STATUS) == GL_FALSE) {
                throw new IllegalStateException(glGetProgramInfoLog(program));
            }
            return program;
        } catch (RuntimeException failure) {
            if (program != 0) {
                glDeleteProgram(program);
            }
            throw failure;
        } finally {
            glDeleteShader(vertex);
            PortalLoadTrace.elapsed(PortalLoadTrace.Field.linkNs, start);
            if (fragment != 0) {
                glDeleteShader(fragment);
            }
        }
    }

    static int compile(int type, String name) {
        try (InputStream stream = BlissPortalMask.class.getResourceAsStream("/assets/optics_portals/shaders/" + name)) {
            if (stream == null) {
                throw new IllegalStateException("Missing portal shader " + name);
            }
            String source = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            for (String include : new String[]{"rim_perlin.glsl", "hull_noise.glsl", "parent_mask.glsl"}) {
                String directive = "#include \"" + include + "\"";
                if (!source.contains(directive)) continue;
                try (var part = BlissPortalMask.class.getResourceAsStream("/assets/optics_portals/shaders/" + include)) {
                    if (part == null) throw new IOException("Missing " + include);
                    source = source.replace(directive, new String(part.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
            int shader = glCreateShader(type);
            glShaderSource(shader, source);
            glCompileShader(shader);
            if (glGetShaderi(shader, GL_COMPILE_STATUS) == GL_FALSE) {
                String error = glGetShaderInfoLog(shader);
                glDeleteShader(shader);
                throw new IllegalStateException(name + ": " + error);
            }
            return shader;
        } catch (IOException failure) {
            throw new IllegalStateException("Could not load portal shader " + name, failure);
        }
    }

    private record Uniforms(int localDepth, int viewProjection, int center, int tangent, int up, int halfSize,
                            int amplitude, int scale, int jitter, int time, int seed, int viewId,
                            int parentView, int exitPlane, int lodStamp, int edgeShape, int steps, int masked, int hosted, int hostVertices) {}

    record Bounds(int x, int y, int width, int height) {
        Bounds intersect(Bounds other) {
            int left = Math.max(x, other.x);
            int bottom = Math.max(y, other.y);
            return new Bounds(left, bottom, Math.min(x + width, other.x + other.width) - left,
                Math.min(y + height, other.y + other.height) - bottom);
        }
    }

    record Path(UUID key, boolean front, Path parent, int depth) {
        static Path enter(Path parent, PortalViews.Root link, Vec3 eye) {
            var source = link.source();
            boolean front = link.volume() != null
                || PortalPose.of(source, ClientPortalViews.animationTime()).side(eye.x, eye.y, eye.z) >= 0;
            int depth = parent == null ? 1 : parent.depth + 1;
            var facet = link.workshop() == null ? null : link.workshop().facet();
            var key = ByteBuffer.allocate(facet == null ? 49 : 53);
            if (parent != null) key.putLong(parent.key.getMostSignificantBits()).putLong(parent.key.getLeastSignificantBits());
            else key.position(16);
            key.putLong(source.id().getMostSignificantBits()).putLong(source.id().getLeastSignificantBits());
            key.putLong(link.target().id().getMostSignificantBits()).putLong(link.target().id().getLeastSignificantBits());
            key.put((byte) (front ? 1 : 0));
            if (facet != null) key.putInt(facet.index);
            return new Path(UUID.nameUUIDFromBytes(key.array()), front, parent, depth);
        }
    }

    record View(PortalViews.Root root, Aperture aperture, Bounds bounds, int query, Path path,
                BlissPortalTerrain.Destination parentScene, int parentId, ProjectedAperture footprint, PortalSampling quality, Matrix3f uvToPixel, Matrix4f volumeToPixel) {
        static View disconnected(PortalViews.Root root, Vec3 eye, Projection projected, Bounds bounds,
                                 View parent, BlissPortalTerrain.Destination scene) {
            var path = Path.enter(parent == null ? null : parent.path(), root, eye);
            return new View(root, Aperture.of(root, eye, 0), bounds, 0, path, scene, parent == null ? 0 : parent.id(),
                projected.footprint(), PortalSampling.NATIVE, null, null);
        }

        double incidenceDegrees() {
            return aperture.incidenceDegrees();
        }

        int id() {
            return aperture.id();
        }

        Vector4f entryPlane() {
            var normal = new Vector3f(aperture.nx(), aperture.ny(), aperture.nz());
            var point = new Vector3f(aperture.x(), aperture.y(), aperture.z());
            if (aperture.volume() != null) {
                if (root.workshop() == null || root.workshop().facet() == null) return null;
                var portal = root.workshop().portal();
                var facet = root.workshop().facet();
                var n = portal.pose().worldVector(facet.normal);
                var offset = portal.pose().worldVector(facet.point.subtract(portal.blueprint().localCenter()));
                normal.set((float)n.x, (float)n.y, (float)n.z);
                point.add((float)offset.x, (float)offset.y, (float)offset.z);
            }
            float offset = normal.dot(point);
            if (parentScene == null) return new Vector4f(normal, offset);
            // An unfolded ray crosses this plane at dot(plane.xyz, ray) * distance = plane.w.
            if (!parentScene.throughCamera()) parentScene.sourceRotation().transform(normal);
            else parentScene.rasterBasis().normal(new Matrix3f()).transform(normal);
            return new Vector4f(normal, offset / parentScene.sourceToDestinationScale());
        }
    }

    private record Projection(Bounds bounds, ProjectedAperture footprint, Matrix3f uvToPixel, Matrix4f volumeToPixel) {}

    private record PendingVisibility(UUID path, int query, long frame, double viewportPixels, double geometric) {}

    private record Visibility(long frame, boolean visible, double coverage, double geometric) {}

    /**
     * An endpoint's opening relative to the eye. U runs along {@code t}, V along {@code u}, and {@code n} faces out.
     * A volume's aperture is its box: centred at {@code (x, y, z)} with world axes and half extents.
     */
    record Aperture(float x, float y, float z, float tx, float ty, float tz, float ux, float uy, float uz,
                            float nx, float ny, float nz, float halfWidth, float halfHeight, float halfDepth,
                            float amplitude, float speed, ShapeDescriptor shape, float seed, int id, VolumePortal volume, art.arcane.portalforge.api.PortalBlueprint blueprint) {
        static Aperture of(PortalViews.Root root, Vec3 eye, int id) {
            if (root.volume() != null) {
                var box = root.volume().volume();
                var center = root.volume().sourceCenter();
                if (root.workshop() != null) {
                    var b = root.workshop().portal().blueprint();
                    var pose = root.workshop().portal().pose();
                    var c = pose.center();
                    var ax = pose.worldVector(new Vec3(1,0,0));
                    var ay = pose.worldVector(new Vec3(0,1,0));
                    var az = pose.worldVector(new Vec3(0,0,1));
                    float hx = box.sizeX()*0.5f, hy = box.sizeY()*0.5f, hz = box.sizeZ()*0.5f;
                    if (b.ellipsoid() != null) {
                        var r = b.ellipsoid().extents();
                        hx = (float) r.x; hy = (float) r.y; hz = (float) r.z;
                    }
                    return new Aperture((float)(c.x-eye.x),(float)(c.y-eye.y),(float)(c.z-eye.z),
                        (float)ax.x,(float)ax.y,(float)ax.z,(float)ay.x,(float)ay.y,(float)ay.z,(float)az.x,(float)az.y,(float)az.z,
                        hx,hy,hz,root.workshop().portal().edge().amplitude(),0,ShapeDescriptor.FULL,0,id,root.volume(),b);
                }
                return new Aperture((float) (center.x - eye.x), (float) (center.y - eye.y), (float) (center.z - eye.z),
                    1, 0, 0, 0, 1, 0, 0, 0, 1, box.sizeX() / 2.0F, box.sizeY() / 2.0F, box.sizeZ() / 2.0F,
                    0, 0, ShapeDescriptor.FULL, 0, id, root.volume(), null);
            }
            var pose = PortalPose.of(root.source(), ClientPortalViews.animationTime());
            var appearance = ClientPortalViews.appearance(root);
            var t = pose.tangent;
            var u = pose.up;
            var n = pose.normal;
            double hw = pose.halfWidth, hh = pose.halfHeight;
            if (root.workshop() != null && root.workshop().portal().blueprint().ellipsoid() != null) {
                var ellipse = root.workshop().portal().blueprint().ellipsoid();
                var placement = root.workshop().portal().pose();
                var col = placement.worldVector(ellipse.surface(placement.localVector(new Vec3(t.x,t.y,t.z))).subtract(ellipse.center()));
                var row = placement.worldVector(ellipse.surface(placement.localVector(new Vec3(u.x,u.y,u.z))).subtract(ellipse.center()));
                hw = col.length(); hh = row.length();
                t = new org.joml.Vector3d(col.x/hw,col.y/hw,col.z/hw);
                u = new org.joml.Vector3d(row.x/hh,row.y/hh,row.z/hh);
            }
            return new Aperture((float) (pose.center.x - eye.x), (float) (pose.center.y - eye.y),
                (float) (pose.center.z - eye.z), (float) t.x, (float) t.y, (float) t.z, (float) u.x, (float) u.y,
                (float) u.z, (float) n.x, (float) n.y, (float) n.z, (float) hw, (float) hh, 0,
                appearance.amplitude(), appearance.speed(), appearance.shape(),
                (root.source().id().hashCode() & 0xFFFF) / 169.0F, id, null, null);
        }

        double incidenceDegrees() {
            double distance = Math.sqrt(x*x + y*y + z*z);
            double cosine = distance == 0 ? 1 : Math.abs(x*nx + y*ny + z*nz) / distance;
            return Math.toDegrees(Math.acos(Math.min(cosine, 1)));
        }

        Aperture facetBounds(MirrorSurface facet,art.arcane.portalforge.api.AuthoredPortal portal) {
            var half = facet.max.subtract(facet.min).scale(0.5);
            var shift = portal.pose().worldVector(facet.min.add(half).subtract(blueprint.localCenter()));
            return new Aperture(x+(float)shift.x,y+(float)shift.y,z+(float)shift.z,tx,ty,tz,ux,uy,uz,nx,ny,nz,
                (float)half.x,(float)half.y,(float)half.z,amplitude,0,shape,seed,id,volume,blueprint);
        }

        boolean intersects(FrustumIntersection frustum) {
            if (volume != null) {
                float dx = Math.abs(tx)*halfWidth + Math.abs(ux)*halfHeight + Math.abs(nx)*halfDepth + amplitude*1.74f + 0.01f;
                float dy = Math.abs(ty)*halfWidth + Math.abs(uy)*halfHeight + Math.abs(ny)*halfDepth + amplitude*1.74f + 0.01f;
                float dz = Math.abs(tz)*halfWidth + Math.abs(uz)*halfHeight + Math.abs(nz)*halfDepth + amplitude*1.74f + 0.01f;
                return frustum.testAab(x-dx,y-dy,z-dz,x+dx,y+dy,z+dz);
            }
            float width = halfWidth + amplitude + 0.01F;
            float height = halfHeight + amplitude + 0.01F;
            float dx = Math.abs(tx) * width + Math.abs(ux) * height;
            float dy = Math.abs(ty) * width + Math.abs(uy) * height;
            float dz = Math.abs(tz) * width + Math.abs(uz) * height;
            return frustum.testAab(x - dx, y - dy, z - dz, x + dx, y + dy, z + dz);
        }

        /** True if every point of the opening is on the hidden side of the parent's exit plane. */
        boolean behindExit(Vec3d normal, double eyeDistance) {
            double reach = Math.abs(tx * normal.x() + ty * normal.y() + tz * normal.z()) * (halfWidth + amplitude)
                + Math.abs(ux * normal.x() + uy * normal.y() + uz * normal.z()) * (halfHeight + amplitude)
                + Math.abs(nx * normal.x() + ny * normal.y() + nz * normal.z()) * (halfDepth + amplitude);
            return x * normal.x() + y * normal.y() + z * normal.z() + eyeDistance - reach >= -0.001;
        }

        Projection project(Matrix4fc transform, int width, int height, float scale, float jitterX, float jitterY,
                           ProjectedAperture parent) {
            float minX = width;
            float minY = height;
            float maxX = 0;
            float maxY = 0;
            var point = new Vector4f();
            int corners = volume == null ? 4 : 8;
            var clip = new ClipVertex[corners];
            boolean crossesEye = false;
            for (int i = 0; i < corners; i++) {
                float u = ((i & 1) * 2 - 1) * (halfWidth + amplitude);
                float v = ((i >> 1 & 1) * 2 - 1) * (halfHeight + amplitude);
                float w = ((i >> 2) * 2 - 1) * (volume == null ? 0 : halfDepth + amplitude);
                transform.transform(point.set(x + tx * u + ux * v + nx * w, y + ty * u + uy * v + ny * w,
                    z + tz * u + uz * v + nz * w, 1));
                clip[i] = new ClipVertex(point.x, point.y, point.z, point.w);
                if (point.w <= 0.001F) {
                    crossesEye = true;
                    continue;
                }
                float pixelX = (point.x / point.w * scale + scale + jitterX) * (0.5F * width);
                float pixelY = (point.y / point.w * scale + scale + jitterY) * (0.5F * height);
                minX = Math.min(minX, pixelX);
                minY = Math.min(minY, pixelY);
                maxX = Math.max(maxX, pixelX);
                maxY = Math.max(maxY, pixelY);
            }
            boolean surrounded = volume != null && Math.abs(x*tx+y*ty+z*tz) < halfWidth + amplitude
                && Math.abs(x*ux+y*uy+z*uz) < halfHeight + amplitude && Math.abs(x*nx+y*ny+z*nz) < halfDepth + amplitude;
            var footprint = surrounded ? parent : parent.opening(clip);
            Matrix3f uvToPixel = null;
            if (volume == null) {
                var origin = pixel(clip[0], width, height, scale, jitterX, jitterY);
                var right = pixel(clip[1], width, height, scale, jitterX, jitterY).sub(origin);
                var up = pixel(clip[2], width, height, scale, jitterX, jitterY).sub(origin);
                float uInset = amplitude / (2 * (halfWidth + amplitude));
                float vInset = amplitude / (2 * (halfHeight + amplitude));
                origin.fma(uInset, right).fma(vInset, up);
                right.mul(1 - 2 * uInset);
                up.mul(1 - 2 * vInset);
                uvToPixel = new Matrix3f().setColumn(0, right).setColumn(1, up).setColumn(2, origin);
            }
            // Homogeneous window x/y and device depth, from block coordinates relative to the box minimum.
            Matrix4f volumeToPixel = volume == null ? null : new Matrix4f()
                .translation(width * (scale + jitterX) * 0.5F, height * (scale + jitterY) * 0.5F, 0.5F)
                .scale(width * scale * 0.5F, height * scale * 0.5F, 0.5F).mul(transform)
                .translate(x,y,z).mul(new Matrix4f().set(new Matrix3f(tx,ty,tz,ux,uy,uz,nx,ny,nz)))
                .translate(blueprint == null ? -halfWidth : -(float)blueprint.localCenter().x,
                    blueprint == null ? -halfHeight : -(float)blueprint.localCenter().y,
                    blueprint == null ? -halfDepth : -(float)blueprint.localCenter().z);
            if (crossesEye) return new Projection(new Bounds(0, 0, width, height), footprint, uvToPixel, volumeToPixel);
            int left = Math.max(0, (int) Math.floor(minX) - 1);
            int bottom = Math.max(0, (int) Math.floor(minY) - 1);
            int right = Math.min(width, (int) Math.ceil(maxX) + 1);
            int top = Math.min(height, (int) Math.ceil(maxY) + 1);
            return new Projection(new Bounds(left, bottom, right - left, top - bottom), footprint, uvToPixel, volumeToPixel);
        }

        private static Vector3f pixel(ClipVertex c, int width, int height, float scale, float jitterX, float jitterY) {
            return new Vector3f((float) (width * 0.5 * (scale * c.x() + (scale + jitterX) * c.w())),
                (float) (height * 0.5 * (scale * c.y() + (scale + jitterY) * c.w())), (float) c.w());
        }

        void bind(Uniforms uniforms, int shapeMode) {
            glUniform3f(uniforms.center(), x, y, z);
            glUniform3f(uniforms.tangent(), tx, ty, tz);
            glUniform3f(uniforms.up(), ux, uy, uz);
            glUniform2f(uniforms.halfSize(), halfWidth, halfHeight);
            glUniform1f(uniforms.amplitude(), amplitude);
            glUniform1f(uniforms.seed(), seed);
            glUniform2f(uniforms.edgeShape(), speed, shapeMode);
            glUniform1ui(uniforms.viewId(), id);
        }
    }

    private static final class ChildTargets implements AutoCloseable {
        private final int program;
        private final int mask;
        private final int owners;
        private final int depth;
        private final Map<Integer, Integer> surfaces = new HashMap<>();
        private final Resolve[] resolves = new Resolve[2];

        private ChildTargets(int width, int height, int program) {
            this.program = program;
            owners = texture(GL_R32UI, width, height);
            depth = texture(GL_DEPTH_COMPONENT32F, width, height);
            mask = glCreateFramebuffers();
            glNamedFramebufferTexture(mask, GL_COLOR_ATTACHMENT0, owners, 0);
            glNamedFramebufferTexture(mask, GL_DEPTH_ATTACHMENT, depth, 0);
            if (glCheckNamedFramebufferStatus(mask, GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
                close();
                throw new IllegalStateException("Incomplete nested aperture framebuffer");
            }
            glProgramUniform1i(program, glGetUniformLocation(program, "children"), 0);
            glProgramUniform1i(program, glGetUniformLocation(program, "childDepth"), 1);
        }

        private int resolve(int frameOwners, int farDistance, int level, int width, int height) {
            int index = resolves[0] == null || resolves[0].owners() == frameOwners ? 0 : 1;
            var target = resolves[index];
            if (target == null) {
                int framebuffer = glCreateFramebuffers();
                glNamedFramebufferTexture(framebuffer, GL_COLOR_ATTACHMENT0, frameOwners, 0);
                target = new Resolve(framebuffer, frameOwners, -1, -1);
            }
            int surface = level == 0 ? 0 : surfaces.computeIfAbsent(level, ignored -> texture(GL_R32F, width, height));
            if (target.far() != farDistance || target.surface() != surface) {
                glNamedFramebufferTexture(target.framebuffer(), GL_COLOR_ATTACHMENT2, surface, 0);
                glNamedFramebufferTexture(target.framebuffer(), GL_COLOR_ATTACHMENT1, farDistance, 0);
                glNamedFramebufferDrawBuffers(target.framebuffer(), new int[]{GL_COLOR_ATTACHMENT0,
                    farDistance == 0 ? GL_NONE : GL_COLOR_ATTACHMENT1, surface == 0 ? GL_NONE : GL_COLOR_ATTACHMENT2});
                target = new Resolve(target.framebuffer(), frameOwners, farDistance, surface);
                resolves[index] = target;
                if (glCheckNamedFramebufferStatus(target.framebuffer(), GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
                    throw new IllegalStateException("Incomplete nested portal resolve framebuffer");
                }
            }
            return target.framebuffer();
        }

        private static int texture(int format, int width, int height) {
            int image = glCreateTextures(GL_TEXTURE_2D);
            glTextureStorage2D(image, 1, format, width, height);
            glTextureParameteri(image, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTextureParameteri(image, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            return image;
        }

        @Override
        public void close() {
            surfaces.values().forEach(id -> glDeleteTextures(id));
            glDeleteFramebuffers(mask);
            for (var target : resolves) {
                if (target != null) glDeleteFramebuffers(target.framebuffer());
            }
            glDeleteTextures(owners);
            glDeleteTextures(depth);
        }

        private record Resolve(int framebuffer, int owners, int far, int surface) {}
    }
}
