package art.arcane.portalforge;

import art.arcane.optics.math.Vec3d;
import com.google.common.collect.ImmutableSet;
import com.mojang.logging.LogUtils;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.texture.pbr.PBRTextureManager;
import net.irisshaders.iris.uniforms.CelestialUniforms;
import net.irisshaders.iris.gl.framebuffer.GlFramebuffer;
import net.irisshaders.iris.targets.RenderTargets;
import net.minecraft.client.Minecraft;
import net.minecraft.core.SectionPos;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryStack;
import org.slf4j.Logger;

import java.util.LinkedHashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.lwjgl.opengl.GL33C.*;
import static org.lwjgl.opengl.GL45C.glBindTextureUnit;

/** Writes the destination's resident near terrain into the main opaque Bliss G-buffer. */
public final class BlissPortalTerrain implements AutoCloseable {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final boolean PROBE = Boolean.getBoolean("optics.portal.terrainProbe");
    private static final int[] TERRAIN_TARGETS = {1, 8, 15};
    private static final int ENTRY_DEPTH_UNIT = 4;
    static final int SPECULAR_UNIT = 5;
    private boolean needsSpecularAtlas;

    private static final boolean DIRECT_REFERENCE = Boolean.getBoolean("optics.portal.directReference");
    private static final boolean NATIVE_CAPTURE_REFERENCE = Boolean.getBoolean("optics.portal.nativeCaptureReference");
    private final PortalCaptureTargets captures = new PortalCaptureTargets();
    private final PortalShadowAtlas shadows = new PortalShadowAtlas();
    private final PortalLightVolume lightVolume = new PortalLightVolume();
    private final PortalTerrainCache cache = new PortalTerrainCache(lightVolume, shadows);
    private final PortalLivingGeometry living = new PortalLivingGeometry();
    private final PortalCreateGeometry create = new PortalCreateGeometry(cache);
    private final VoxyPortalTerrain voxy = new VoxyPortalTerrain(cache);
    private final BlissPortalTranslucency translucency = new BlissPortalTranslucency();
    private final PortalRfLighting rfLighting = new PortalRfLighting();
    private final PortalVaporLighting vaporLighting = new PortalVaporLighting();
    private final PortalWeatherLighting weatherLighting = new PortalWeatherLighting();
    private RenderTargets targets;
    private GlFramebuffer framebuffer;
    private TerrainProgram terrain;
    private int clearProgram;
    private int clearView;
    private int clearVao;
    private int probeFrames;
    private boolean failed;
    private boolean coreReady;
    private boolean requested;
    private final Map<UUID, Opening> openings = new HashMap<>();
    private long presentation;

    private static final class Opening {
        final UUID target;
        final PortalSection.Key center;
        final long requested = System.nanoTime();
        long seen;
        boolean presented;

        Opening(UUID target, PortalSection.Key center) {
            this.target = target;
            this.center = center;
        }
    }

    public void warmup(BlissPortalMask mask) {
        int previous = glGetInteger(GL_CURRENT_PROGRAM);
        try {
            mask.warmup();
            preparePrograms();
            shadows.warmup();
            captures.warmup();
            translucency.warmup();
            lightVolume.warmup();
        } catch (RuntimeException failure) {
            failed = true;
            close();
            mask.close();
            LOGGER.error("Could not prepare the AuramBliss portal programs", failure);
        } finally {
            glUseProgram(previous);
        }
    }

    public void beginFrame(BlissPortalMask mask, RenderTargets targets, int frame) {
        PortalFrameBudget.FRAME.begin(frame, Minecraft.getInstance().options.framerateLimit().get());
        if (!failed && terrain == null) warmup(mask);
        presentation++;
        requested = false;
        if (!openings.isEmpty()) openings.values().removeIf(open -> open.seen + 1 < presentation);
        coreReady = framebuffer != null && mask.prepared(targets.getCurrentWidth(), targets.getCurrentHeight()) && terrain != null;
        long start = PortalLoadTrace.start();
        if (cache.beginFrame()) {
            openings.clear();
            living.close();
            voxy.close();
            rfLighting.close();
            vaporLighting.close();
            weatherLighting.close();
        }
        PortalLoadTrace.elapsed(PortalLoadTrace.Field.scanNs, start);
    }

    void request(PortalViews.Root root, boolean primary) {
        requested = true;
        var id = root.source().id();
        var target = root.target().id();
        var center = center(root);
        var opening = openings.get(id);
        if (opening == null || !opening.target.equals(target) || !opening.center.equals(center)) {
            opening = new Opening(target, center);
            openings.put(id, opening);
        }
        opening.seen = presentation;
        cache.prioritize(center, primary);
    }

    public void render(BlissPortalMask mask, Matrix4fc view, Matrix4fc projection, float scale, int jitterFrame, int frame,
                       float time, RenderTargets renderTargets, ImmutableSet<Integer> flipped, float sunPathRotation, BlissPortalLighting lighting) {
        captures.beginFrame();
        living.beginFrame();
        translucency.beginFrame(frame);
        voxy.finish(frame);
        vaporLighting.finish(cache, frame);
        if (failed || mask.texture() == 0) {
            ClientPortalViews.demand(Set.of());
            if (failed || framebuffer != null || !requested) return;
        }

        shadows.beginFrame();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var viewport = stack.mallocInt(4);
            var scissorBox = stack.mallocInt(4);
            var colorMasks = stack.malloc(TERRAIN_TARGETS.length * 4);
            glGetIntegerv(GL_VIEWPORT, viewport);
            glGetIntegerv(GL_SCISSOR_BOX, scissorBox);
            for (int i = 0; i < TERRAIN_TARGETS.length; i++) {
                colorMasks.position(i * 4);
                glGetBooleani_v(GL_COLOR_WRITEMASK, i, colorMasks);
            }
            colorMasks.rewind();
            int previousDraw = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
            int previousRead = glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
            int previousVao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
            int previousArray = glGetInteger(GL_ARRAY_BUFFER_BINDING);
            int previousProgram = glGetInteger(GL_CURRENT_PROGRAM);
            int depthFunc = glGetInteger(GL_DEPTH_FUNC);
            boolean depthMask = glGetBoolean(GL_DEPTH_WRITEMASK);
            boolean depthTest = glIsEnabled(GL_DEPTH_TEST);
            boolean scissor = glIsEnabled(GL_SCISSOR_TEST);
            boolean cull = glIsEnabled(GL_CULL_FACE);
            int frontFace = glGetInteger(GL_FRONT_FACE);
            int cullFace = glGetInteger(GL_CULL_FACE_MODE);
            boolean stencil = glIsEnabled(GL_STENCIL_TEST);
            boolean[] blending = new boolean[TERRAIN_TARGETS.length];
            for (int i = 0; i < blending.length; i++) {
                blending[i] = glIsEnabledi(GL_BLEND, i);
            }
            int activeTexture = glGetInteger(GL_ACTIVE_TEXTURE);
            glActiveTexture(GL_TEXTURE0);
            int texture0 = glGetInteger(GL_TEXTURE_BINDING_2D);
            int sampler0 = glGetInteger(GL_SAMPLER_BINDING);
            glActiveTexture(GL_TEXTURE1);
            int texture1 = glGetInteger(GL_TEXTURE_BINDING_2D);
            int sampler1 = glGetInteger(GL_SAMPLER_BINDING);
            glActiveTexture(GL_TEXTURE0 + ENTRY_DEPTH_UNIT);
            int entryTexture = glGetInteger(GL_TEXTURE_BINDING_2D);
            int entrySampler = glGetInteger(GL_SAMPLER_BINDING);
            int previousSpecular = glGetIntegeri(GL_TEXTURE_BINDING_2D, SPECULAR_UNIT);
            int previousSpecularSampler = glGetIntegeri(GL_SAMPLER_BINDING, SPECULAR_UNIT);
            glActiveTexture(GL_TEXTURE1);
            try {
                if (framebuffer == null) {
                    PortalFrameBudget.FRAME.run(PortalFrameBudget.Work.MASK, () -> prepare(renderTargets, flipped));
                    return;
                }
                framebuffer.bindAsDrawBuffer();
                int width = targets.getCurrentWidth();
                int height = targets.getCurrentHeight();
                glViewport(0, 0, width, height);
                glEnable(GL_SCISSOR_TEST);
                for (int i = 0; i < blending.length; i++) {
                    glDisablei(GL_BLEND, i);
                }
                glDisable(GL_CULL_FACE);
                glFrontFace(GL_CCW);
                glCullFace(GL_BACK);
                glDisable(GL_STENCIL_TEST);
                glEnable(GL_DEPTH_TEST);
                glDepthMask(true);
                glBindSampler(1, 0);
                glBindTexture(GL_TEXTURE_2D, mask.texture());
                glActiveTexture(GL_TEXTURE0 + ENTRY_DEPTH_UNIT);
                glBindSampler(ENTRY_DEPTH_UNIT, 0);
                glBindTexture(GL_TEXTURE_2D, mask.entryDepth());
                glActiveTexture(GL_TEXTURE0);
                glBindSampler(0, 0);
                var game = Minecraft.getInstance();
                int atlas = game.getTextureManager().getTexture(InventoryMenu.BLOCK_ATLAS).getId();
                if (needsSpecularAtlas) {
                    var specular = PBRTextureManager.INSTANCE.getOrLoadHolder(atlas).specularTexture();
                    glBindTextureUnit(SPECULAR_UNIT, specular.getId());
                    glBindSampler(SPECULAR_UNIT, 0);
                }
                glBindTextureUnit(0, atlas);
                var skyLight = new CelestialUniforms(sunPathRotation).getShadowLightPositionInWorldSpace();

                var eye = game.gameRenderer.getMainCamera().getPosition();
                var projectionView = new Matrix4f(projection).mul(view);
                var rootEye = new Vec3d(eye.x, eye.y, eye.z);
                float jitterX = BlissPortalMask.jitterX(jitterFrame, width);
                float jitterY = BlissPortalMask.jitterY(jitterFrame, height);
                int stamp = (frame & 0x3FFFFF) + 1;
                int nearDepth = renderTargets.getDepthTexture();
                Set<UUID> demand = new LinkedHashSet<>();
                int draws = 0;
                create.beginFrame(game.level.getGameTime(), game.getFrameTime(), ClientShips.sampleTime);
                // Resolving a parent appends its children to the queue.
                for (int index = 0; index < mask.views().size(); index++) {
                    var candidate = mask.views().get(index);
                    if (!hasCenter(candidate.root())) continue;
                    var path = Destination.of(candidate, rootEye, projectionView, view);
                    if (path.depthClip()) glBindTextureUnit(ENTRY_DEPTH_UNIT, mask.surfaceDepth(candidate));
                    boolean recentlyVisible = mask.recentlyVisible(candidate.path().key());
                    if (recentlyVisible) PortalLoadTrace.add(PortalLoadTrace.Field.visible, 1);
                    long stage = PortalLoadTrace.start();
                    var binding = recentlyVisible && !DIRECT_REFERENCE ? lighting.cache.select(candidate, path, jitterX, jitterY) : null;
                    PortalLoadTrace.elapsed(PortalLoadTrace.Field.captureNs, stage);
                    lighting.capture(candidate.id(), binding);
                    if (binding != null && binding.held()) {
                        PortalLoadTrace.add(PortalLoadTrace.Field.held, 1);
                        // The aperture and foreground continue to use this presentation's mask and entry depth.
                        clearViewDepth(candidate);
                        lighting.cache.retain(mask, candidate, demand, voxy, frame);
                        lightVolume.request(candidate, frame);
                        var environment = ClientPortalViews.environment(candidate.root().target().id());
                        if (environment != null) lighting.ready(candidate, path, environment.state(), null, null, null, null, null);
                        continue;
                    }
                    boolean capture = recentlyVisible && !DIRECT_REFERENCE
                        && (NATIVE_CAPTURE_REFERENCE || candidate.quality().density() < 1);
                    if (capture) capture = captures.prepare(PortalCrop.forView(candidate,
                        NATIVE_CAPTURE_REFERENCE ? 1 : candidate.quality().density(), width, height));
                    stage = PortalLoadTrace.start();
                    try (var viewStack = MemoryStack.stackPush()) {
                        draws += drawView(candidate, path, scale, jitterX, jitterY, viewStack, capture, recentlyVisible);
                    }
                    PortalLoadTrace.elapsed(PortalLoadTrace.Field.drawNs, stage);
                    stage = PortalLoadTrace.start();
                    var environment = ClientPortalViews.environment(candidate.root().target().id());
                    if (environment != null) {
                        var state = environment.state();
                        var shadow = recentlyVisible && state.dimension().hasSkyLight()
                            ? shadows.request(candidate, path, state.sky().sunAngle(),
                                candidate.root().target().opening().dimension().equals(game.level.dimension().location()) ? skyLight : null) : null;
                        var region = recentlyVisible ? lightVolume.request(candidate, frame) : null;
                        long field = PortalLoadTrace.start();
                        var rf = recentlyVisible ? rfLighting.sample(candidate, path, frame) : null;
                        PortalLoadTrace.elapsed(PortalLoadTrace.Field.rfNs, field);
                        field = PortalLoadTrace.start();
                        var vapor = recentlyVisible ? vaporLighting.sample(candidate, path, cache, frame, state) : null;
                        PortalLoadTrace.elapsed(PortalLoadTrace.Field.vaporNs, field);
                        field = PortalLoadTrace.start();
                        var weather = recentlyVisible ? weatherLighting.sample(candidate, path) : null;
                        PortalLoadTrace.elapsed(PortalLoadTrace.Field.weatherNs, field);
                        lighting.ready(candidate, path, state, shadow, region == null ? null : region.sample(path), rf, vapor, weather);
                    }
                    PortalLoadTrace.elapsed(PortalLoadTrace.Field.fieldsNs, stage);
                    stage = PortalLoadTrace.start();
                    int distance = 0;
                    if (recentlyVisible) {
                        distance = voxy.render(mask, candidate, path, projection, view, frame, stamp, width, height,
                            nearDepth, scale, jitterX, jitterY, capture ? captures : null, clearVao);
                    } else {
                        // Draw queries do not suppress Voxy's compute traversal. Wait for asynchronous coverage.
                        voxy.keepResident(candidate.path().key(), frame);
                    }
                    PortalLoadTrace.elapsed(PortalLoadTrace.Field.voxyNs, stage);
                    if (distance != 0) lighting.voxyDistances(distance, stamp);
                    translucency.add(candidate, path, distance != 0 && voxy.supportsTranslucency(), capture);
                    var requested = new LinkedHashSet<UUID>();
                    stage = PortalLoadTrace.start();
                    mask.refine(candidate, path, nearDepth, distance, stamp, scale, jitterX, jitterY, time, demand, requested,
                        link -> {
                            request(link, false);
                            return ready(link);
                        });
                    PortalLoadTrace.elapsed(PortalLoadTrace.Field.refineNs, stage);
                    lighting.cache.track(candidate, requested);
                }
                for (var source : demand) {
                    var opening = openings.get(source);
                    if (opening != null) opening.seen = presentation;
                }
                ClientPortalViews.demand(demand);
                long shadowStart = PortalLoadTrace.start();
                lighting.shadowAtlases(shadows.render(mask, cache, voxy, create, living, frame, stack));
                PortalLoadTrace.elapsed(PortalLoadTrace.Field.shadowNs, shadowStart);
                long lightStart = PortalLoadTrace.start();
                lightVolume.update(frame);
                PortalLoadTrace.elapsed(PortalLoadTrace.Field.lightNs, lightStart);
                lighting.lightVolumes(lightVolume.texture(), rfLighting.texture(), vaporLighting.texture());
                lighting.weatherAtlas(weatherLighting.texture());
                lighting.publish(mask);
                if (PROBE && probeFrames++ % 60 == 0) {
                    inspect(mask, draws, scale);
                }
            } finally {
                if (needsSpecularAtlas) {
                    glActiveTexture(GL_TEXTURE0 + SPECULAR_UNIT);
                    glBindTexture(GL_TEXTURE_2D, previousSpecular);
                    glBindSampler(SPECULAR_UNIT, previousSpecularSampler);
                }
                glActiveTexture(GL_TEXTURE0 + ENTRY_DEPTH_UNIT);
                glBindTexture(GL_TEXTURE_2D, entryTexture);
                glBindSampler(ENTRY_DEPTH_UNIT, entrySampler);
                glActiveTexture(GL_TEXTURE1);
                glBindTexture(GL_TEXTURE_2D, texture1);
                glBindSampler(1, sampler1);
                glActiveTexture(GL_TEXTURE0);
                glBindTexture(GL_TEXTURE_2D, texture0);
                glBindSampler(0, sampler0);
                glActiveTexture(activeTexture);
                glUseProgram(previousProgram);
                glBindVertexArray(previousVao);
                glBindBuffer(GL_ARRAY_BUFFER, previousArray);
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER, previousDraw);
                glBindFramebuffer(GL_READ_FRAMEBUFFER, previousRead);
                glViewport(viewport.get(0), viewport.get(1), viewport.get(2), viewport.get(3));
                glScissor(scissorBox.get(0), scissorBox.get(1), scissorBox.get(2), scissorBox.get(3));
                for (int i = 0; i < blending.length; i++) {
                    int offset = i * 4;
                    glColorMaski(i, colorMasks.get(offset) != 0, colorMasks.get(offset + 1) != 0,
                        colorMasks.get(offset + 2) != 0, colorMasks.get(offset + 3) != 0);
                    if (blending[i]) {
                        glEnablei(GL_BLEND, i);
                    }
                }
                glDepthMask(depthMask);
                glDepthFunc(depthFunc);
                restore(GL_DEPTH_TEST, depthTest);
                restore(GL_SCISSOR_TEST, scissor);
                glFrontFace(frontFace);
                glCullFace(cullFace);
                restore(GL_CULL_FACE, cull);
                restore(GL_STENCIL_TEST, stencil);
            }
        } catch (IllegalStateException failure) {
            failed = true;
            close();
            LOGGER.error("Could not draw the AuramBliss portal terrain", failure);
        }
    }

    public void renderTranslucents(BlissPortalMask mask, Matrix4fc projection, float scale, int jitterFrame,
                                    RenderTargets targets, BlissPortalLighting lighting) {
        long start = PortalLoadTrace.start();
        translucency.render(mask, cache, voxy, projection, scale, jitterFrame, targets, lighting);
        PortalLoadTrace.elapsed(PortalLoadTrace.Field.translucentNs, start);
    }

    private int drawView(BlissPortalMask.View candidate, Destination path, float scale, float jitterX, float jitterY,
                         MemoryStack stack, boolean capture, boolean recentlyVisible) {
        long wait = PortalLoadTrace.start();
        glBeginConditionalRender(candidate.query(), GL_QUERY_WAIT);
        PortalLoadTrace.elapsed(candidate.parentScene() == null ? PortalLoadTrace.Field.rootWaitNs : PortalLoadTrace.Field.childWaitNs, wait);
        try {
            clearDepth(candidate);
            int width = targets.getCurrentWidth(), height = targets.getCurrentHeight();
            PortalCrop crop = capture ? PortalCrop.forView(candidate, NATIVE_CAPTURE_REFERENCE ? 1 : candidate.quality().density(), width, height) : null;
            if (capture) captures.begin(crop, width, height, stack);
            glUseProgram(terrain.id());
            glUniform1i(terrain.capture(), capture ? 1 : 0);
            if (capture) crop.sourceCoordinates(terrain.sourceCoordinates());
            int samples = PROBE && probeFrames % 60 == 0 ? glGenQueries() : 0;
            if (samples != 0) glBeginQuery(GL_SAMPLES_PASSED, samples);
            boolean stable = crop != null && crop.stable();
            int draws = drawGeometry(candidate, path, scale, stable ? 0 : jitterX, stable ? 0 : jitterY, stack, recentlyVisible);
            if (samples != 0) {
                glEndQuery(GL_SAMPLES_PASSED);
                LOGGER.info("Optics opaque samples path={} coverage={} density={} captured={} passed={} draws={}",
                    candidate.path().key(), candidate.footprint().coverage(), capture && !NATIVE_CAPTURE_REFERENCE ? candidate.quality().density() : 1,
                    capture, glGetQueryObjectui(samples, GL_QUERY_RESULT), draws);
                glDeleteQueries(samples);
            }
            if (capture) {
                framebuffer.bindAsDrawBuffer();
                captures.resolve(candidate, clearVao, width, height, path.depthClip(), stack);
            }
            return draws;
        } finally {
            glEndConditionalRender();
        }
    }

    private int drawGeometry(BlissPortalMask.View candidate, Destination path, float scale, float jitterX, float jitterY,
                             MemoryStack stack, boolean recentlyVisible) {
        int draws = 0;
        var frustum = new FrustumIntersection(path.projection());
        boolean bound = false;
        var dimension = candidate.root().target().opening().dimension();
        var plane = path.clipNormal();
        for (var entry : cache.sections().entrySet()) {
            var mesh = entry.getValue().mesh();
            if (mesh == null || !entry.getKey().dimension().equals(dimension)) {
                continue;
            }
            var section = SectionPos.of(entry.getKey().section());
            float x = (float) (section.minBlockX() - path.eye().x());
            float y = (float) (section.minBlockY() - path.eye().y());
            float z = (float) (section.minBlockZ() - path.eye().z());
            if (!frustum.testAab(x, y, z, x + 16, y + 16, z + 16)) {
                continue;
            }
            float distance = (float) ((section.minBlockX() - path.exit().x()) * plane.x()
                + (section.minBlockY() - path.exit().y()) * plane.y()
                + (section.minBlockZ() - path.exit().z()) * plane.z());
            if (distance + Math.min(0, 16 * plane.x()) + Math.min(0, 16 * plane.y()) + Math.min(0, 16 * plane.z()) > 0) {
                continue;
            }
            if (!bound) {
                bound = true;
                // Crossed foliage models supply both windings at the same depth, with different normals.
                glEnable(GL_CULL_FACE);
                glFrontFace(path.reversesWinding() ? GL_CW : GL_CCW);
                bindTerrain(candidate, path, scale, jitterX, jitterY, stack);
                glUniform4f(terrain.geometry().cut(), 0, 0, 0, 1);
            }
            glUniform1i(terrain.geometry().rotating(), 0);
            glUniform3f(terrain.geometry().sectionOffset(), x, y, z);
            glUniform4f(terrain.geometry().exitPlane(), (float) plane.x(), (float) plane.y(), (float) plane.z(), distance);
            mesh.drawWithoutCamera(candidate.root().cameraBlock());
            draws++;
        }
        if (bound) {
            glDisable(GL_CULL_FACE);
            glFrontFace(GL_CCW);
        }
        long actorStart = PortalLoadTrace.start();
        var machinery = create.in(dimension, path.focus());
        if (!machinery.isEmpty()) {
            if (!bound) bindTerrain(candidate, path, scale, jitterX, jitterY, stack);
            draws += create.drawView(machinery, terrain.geometry(), path, frustum, dimension);
        }
        PortalLoadTrace.elapsed(PortalLoadTrace.Field.actorNs, actorStart);
        if (recentlyVisible && living.hasActors(dimension)) {
            long livingStart = PortalLoadTrace.start();
            bindTerrain(candidate, path, scale, jitterX, jitterY, stack);
            draws += living.draw(dimension, path.eye(), path, frustum, terrain.geometry(), cache, needsSpecularAtlas);
            PortalLoadTrace.elapsed(PortalLoadTrace.Field.livingNs, livingStart);
        }
        return draws;
    }

    private void bindTerrain(BlissPortalMask.View candidate, Destination path, float scale, float jitterX, float jitterY,
                             MemoryStack stack) {
        glUseProgram(terrain.id());
        glUniform1ui(terrain.viewId(), candidate.id());
        glUniform1f(terrain.scale(), scale);
        glUniform2f(terrain.jitter(), jitterX, jitterY);
        glUniformMatrix4fv(terrain.projection(), false, path.projection().get(stack.mallocFloat(16)));
        glUniformMatrix3fv(terrain.sourceRotation(), false, path.sourceRotation().get(stack.mallocFloat(9)));
        glUniformMatrix3fv(terrain.viewRotation(), false, path.viewRotation().get(stack.mallocFloat(9)));
        glUniform1i(terrain.depthClip(), path.depthClip() ? 1 : 0);
    }

    public void prepareViews() {
        PortalLoadTrace.add(PortalLoadTrace.Field.sections, ClientPortalViews.sectionKeys().size());
        if (!cache.hasMeshWork()) {
            cache.clearPriorities();
            return;
        }
        int vao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
        int array = glGetInteger(GL_ARRAY_BUFFER_BINDING);
        try {
            long meshStart = PortalLoadTrace.start();
            cache.updateMeshes();
            PortalLoadTrace.elapsed(PortalLoadTrace.Field.meshNs, meshStart);
        } finally {
            cache.clearPriorities();
            glBindVertexArray(vao);
            glBindBuffer(GL_ARRAY_BUFFER, array);
        }
    }

    boolean ready(PortalViews.Root root) {
        var opening = openings.get(root.source().id());
        if (opening == null || !opening.target.equals(root.target().id()) || !opening.center.equals(center(root))) return false;
        if (failed || !coreReady || !hasCenter(root) || ClientPortalViews.environment(root.target().id()) == null) {
            opening.presented = false;
            return false;
        }
        if (!opening.presented) {
            if (!cache.coherent(opening.center, System.nanoTime() - opening.requested)) return false;
            opening.presented = true;
        }
        return true;
    }

    private PortalSection.Key center(PortalViews.Root link) {
        var target = link.target().opening();
        return new PortalSection.Key(target.dimension(), SectionPos.asLong(link.destinationBlock(ClientPortalViews.animationTime())));
    }

    private boolean hasCenter(PortalViews.Root link) {
        var key = center(link);
        var center = cache.sections().get(key);
        if (ClientPortalViews.section(key) == null) return false;
        if (center != null && center.drawable()) PortalLoadTrace.add(PortalLoadTrace.Field.center, 1);
        return center != null && center.drawable();
    }

    private void clearViewDepth(BlissPortalMask.View candidate) {
        glBeginConditionalRender(candidate.query(), GL_QUERY_WAIT);
        clearDepth(candidate);
        glEndConditionalRender();
    }

    private void clearDepth(BlissPortalMask.View candidate) {
        var bounds = candidate.bounds();
        glScissor(bounds.x(), bounds.y(), bounds.width(), bounds.height());
        glDepthFunc(GL_ALWAYS);
        for (int i = 0; i < TERRAIN_TARGETS.length; i++) glColorMaski(i, false, false, false, false);
        glUseProgram(clearProgram);
        glUniform1ui(clearView, candidate.id());
        glBindVertexArray(clearVao);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        for (int i = 0; i < TERRAIN_TARGETS.length; i++) glColorMaski(i, true, true, true, true);
        glDepthFunc(GL_LESS);
    }

    private void prepare(RenderTargets renderTargets, ImmutableSet<Integer> flipped) {
        if (framebuffer == null) {
            targets = renderTargets;
            framebuffer = targets.createGbufferFramebuffer(flipped, TERRAIN_TARGETS);
        }
        preparePrograms();
    }

    private void preparePrograms() {
        if (terrain == null) {
            int id = BlissPortalMask.link("terrain.vert", "terrain.frag");
            terrain = new TerrainProgram(id, glGetUniformLocation(id, "viewId"), glGetUniformLocation(id, "destinationProjection"),
                glGetUniformLocation(id, "sourceRotation"), glGetUniformLocation(id, "viewRotation"),
                glGetUniformLocation(id, "renderScale"), glGetUniformLocation(id, "jitter"),
                glGetUniformLocation(id, "depthClip"), glGetUniformLocation(id, "captureGeometry"), glGetUniformLocation(id, "sourceCoordinates"), PortalCreateGeometry.Program.of(id));
            glUseProgram(id);
            glUniform1i(glGetUniformLocation(id, "owners"), 1);
            glUniform1i(glGetUniformLocation(id, "blockAtlas"), 0);
            var options = Iris.getCurrentPack().orElseThrow().getShaderPackOptions().getOptionValues();
            int emission = Integer.parseInt(options.getStringValueOrDefault("EMISSIVE_TYPE"));
            needsSpecularAtlas = emission >= 2;
            glUniform1i(glGetUniformLocation(id, "emissiveType"), emission);
            glUniform1i(glGetUniformLocation(id, "specularAtlas"), SPECULAR_UNIT);
            glUniform1i(glGetUniformLocation(id, "entryDepth"), ENTRY_DEPTH_UNIT);
            clearProgram = BlissPortalMask.link("terrain_depth.vert", "terrain_depth.frag");
            clearView = glGetUniformLocation(clearProgram, "viewId");
            glUseProgram(clearProgram);
            glUniform1i(glGetUniformLocation(clearProgram, "owners"), 1);
            clearVao = glGenVertexArrays();
        }
    }

    private void inspect(BlissPortalMask mask, int draws, float scale) {
        int previousPack = glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            framebuffer.bindAsReadBuffer();
            glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
            var depth = stack.mallocFloat(1);
            int passing = 0;
            for (var candidate : mask.views()) {
                passing += glGetQueryObjecti(candidate.query(), GL_QUERY_RESULT) != 0 ? 1 : 0;
            }
            var bounds = mask.views().getFirst().bounds();
            glReadPixels(bounds.x() + bounds.width() / 2, bounds.y() + bounds.height() / 2,
                1, 1, GL_DEPTH_COMPONENT, GL_FLOAT, depth);
            LOGGER.info("Optics terrain probe draws={} passingApertures={} uploads={} bytes={} depth={} gl={}",
                draws, passing, cache.uploads(), cache.uploadedBytes(), depth.get(0), glGetError());
            var center = mask.probeViewAt((int) (targets.getCurrentWidth() * scale / 2),
                (int) (targets.getCurrentHeight() * scale / 2), stack);
            if (center != null) {
                LOGGER.info("Optics nested portal probe depth={} inactive={} gl={}", center.path().depth(),
                    center.root().inactive(), glGetError());
            }
        } finally {
            glBindBuffer(GL_PIXEL_PACK_BUFFER, previousPack);
        }
    }

    private static void restore(int capability, boolean enabled) {
        if (enabled) {
            glEnable(capability);
        } else {
            glDisable(capability);
        }
    }

    @Override
    public void close() {
        openings.clear();
        captures.close();
        shadows.close();
        lightVolume.close();
        rfLighting.close();
        vaporLighting.close();
        weatherLighting.close();
        translucency.close();
        voxy.close();
        living.close();
        cache.close();
        if (framebuffer != null) {
            targets.destroyFramebuffer(framebuffer);
            framebuffer = null;
        }
        if (terrain != null) {
            glDeleteProgram(terrain.id());
            terrain = null;
        }
        glDeleteProgram(clearProgram);
        clearProgram = 0;
        glDeleteVertexArrays(clearVao);
        clearVao = 0;
    }

    private record TerrainProgram(int id, int viewId, int projection, int sourceRotation, int viewRotation,
                                  int scale, int jitter, int depthClip, int capture, int sourceCoordinates, PortalCreateGeometry.Program geometry) {}

    /**
     * The virtual camera for one view. Destination geometry is kept where {@code dot(p - exit, clipNormal) <= 0}.
     * {@code focus} is a stable point in the destination for cached regions. With {@code depthClip}, destination
     * fragments in front of the mask's entry depth are also dropped, which cuts a volume's view to its surface.
     */
    record Destination(Vec3d eye, Vec3d exit, Vec3d clipNormal, float sourceToDestinationScale, Matrix4f projection,
                               Matrix3f sourceRotation, Matrix3f rasterBasis, Matrix3f viewRotation, Vec3d focus, boolean depthClip) {
        boolean throughCamera() {
            // Rigid portal and mirror paths share one matrix for rays and normals.
            return rasterBasis != sourceRotation;
        }

        boolean reversesWinding() {
            return rasterBasis.determinant() < 0;
        }

        static Destination of(BlissPortalMask.View candidate, Vec3d rootEye, Matrix4fc projectionView, Matrix4fc view) {
            var root = candidate.root();
            if (root.workshop() == null && root.volume() != null) return volume(root.volume(), rootEye, projectionView, view);
            var parent = candidate.parentScene();
            var eye = parent == null ? rootEye : parent.eye();
            double time = ClientPortalViews.animationTime();
            if (root.cameraBlock() != null) return viewer(candidate, projectionView, view, parent);
            if (root.workshop() != null && root.workshop().facet() != null)
                return reflectSurface(root.workshop(),eye,projectionView,view,parent);
            var source = PortalPose.of(root.source(), time);
            var end = DimensionalRifts.exit(root, candidate.path().front());
            var target = root.mirror() ? source : PortalPose.of(end, time);
            var link = PortalPose.link(root.source(), source, end, target, candidate.path().front());
            // The view matrices map destination directions back to the source, the inverse of the link rotation.
            var inverse = link.rotation().transpose(new org.joml.Matrix3d());
            var rotation = new Matrix3f((float) inverse.m00, (float) inverse.m01, (float) inverse.m02,
                (float) inverse.m10, (float) inverse.m11, (float) inverse.m12,
                (float) inverse.m20, (float) inverse.m21, (float) inverse.m22);
            float scale = (float) link.scale();
            var raster = new Matrix4f(parent == null ? projectionView : parent.projection())
                .mul(new Matrix4f(rotation)).scale(1.0F / scale);
            // A fixed display skews rays toward its optical center but lighting still needs an orthogonal frame.
            var rasterBasis = parent != null && parent.throughCamera()
                ? parent.rasterBasis().mul(rotation,new Matrix3f()) : rotation;
            if (parent != null) {
                parent.sourceRotation().mul(rotation, rotation);
                scale *= parent.sourceToDestinationScale();
            }
            var virtualEye = link.point(eye.x(), eye.y(), eye.z());
            var exit = new Vec3d(link.exit().x, link.exit().y, link.exit().z);
            var clip = link.clipNormal();
            // A surface mirror sees the room in front of the substrate. Exclude the host's own
            // coplanar geometry from the reflected scene; the live entrance depth stays exact.
            if (root.mirror() && root.source().host() != null)
                exit = exit.subtract(new Vec3d(clip.x, clip.y, clip.z).multiply(0.001));
            if (root.volume() != null) {
                // Every surface has a different entry depth. Keep the whole forward hemisphere here.
                var sourceView = parent == null ? view : new Matrix4f(view).mul(new Matrix4f(parent.rasterBasis()));
                var forward = sourceView.positiveZ(new org.joml.Vector3f()).negate();
                if (sourceView.determinant3x3() < 0) forward.negate();
                var normal = link.direction(-forward.x,-forward.y,-forward.z);
                var cameraEye = new Vec3d(virtualEye.x,virtualEye.y,virtualEye.z);
                var authored = root.workshop().portal();
                var bp = authored.blueprint();
                var local = authored.pose().localPoint(bp,new net.minecraft.world.phys.Vec3(eye.x(),eye.y(),eye.z()));
                var v = bp.markers();
                boolean outside = bp.ellipsoid() != null ? bp.ellipsoid().squaredRadius(local) > 1
                    : local.x < 0 || local.y < 0 || local.z < 0 || local.x > v.sizeX() || local.y > v.sizeY() || local.z > v.sizeZ();
                return new Destination(cameraEye,cameraEye,new Vec3d(normal.x,normal.y,normal.z),scale,
                    raster,
                    rotation,rasterBasis,new Matrix3f(view).mul(rotation),exit,outside);
            }
            return new Destination(new Vec3d(virtualEye.x, virtualEye.y, virtualEye.z), exit,
                new Vec3d(clip.x, clip.y, clip.z), scale,
                raster,
                rotation, rasterBasis, new Matrix3f(view).mul(rotation), exit, false);
        }

        private static Destination reflectSurface(WorkshopView workshop, Vec3d eye, Matrix4fc projection, Matrix4fc view, Destination parent) {
            var portal = workshop.portal();
            var facet = workshop.facet();
            var point = portal.pose().worldPoint(portal.blueprint(),facet.point);
            var n = portal.pose().worldVector(facet.normal);
            var plane = new Vec3d(point.x,point.y,point.z);
            var normal = new Vec3d(n.x,n.y,n.z);
            double side = eye.subtract(plane).dot(normal);
            var reflected = eye.subtract(normal.multiply(2*side));
            var matrix = new Matrix4f().reflection((float)n.x,(float)n.y,(float)n.z,0);
            var rotation = new Matrix3f(matrix);
            var raster = new Matrix4f(parent == null ? projection : parent.projection()).mul(matrix);
            var basis = parent != null && parent.throughCamera()
                ? parent.rasterBasis().mul(rotation, new Matrix3f()) : rotation;
            if (parent != null) parent.sourceRotation().mul(rotation, rotation);
            return new Destination(reflected,plane,normal.multiply(side >= 0 ? -1 : 1),
                parent == null ? 1 : parent.sourceToDestinationScale(), raster,rotation,basis,new Matrix3f(view).mul(rotation),plane,false);
        }

        /** Project one fixed 70-degree camera image onto the same plane used by the display mask. */
        private static Destination viewer(BlissPortalMask.View candidate, Matrix4fc projection, Matrix4fc view, Destination parent) {
            var workshop = candidate.root().workshop();
            var camera = workshop.portal().camera();
            var forward = Vec3.directionFromRotation(camera.pitch(), camera.yaw());
            var right = Vec3.directionFromRotation(0, camera.yaw() + 90);
            var up = right.cross(forward);
            var lens = new Matrix3f().setColumn(0, right.toVector3f()).setColumn(1, up.toVector3f())
                .setColumn(2, forward.toVector3f()).transpose();

            var aperture = candidate.aperture();
            var centerRay = new Vector3f(aperture.x(), aperture.y(), aperture.z());
            var horizontal = new Vector3f(aperture.tx(), aperture.ty(), aperture.tz());
            var vertical = new Vector3f(aperture.ux(), aperture.uy(), aperture.uz());
            var normal = new Vector3f(aperture.nx(), aperture.ny(), aperture.nz());
            float halfHeight = aperture.halfHeight();
            var facet = workshop.facet();
            if (facet != null) {
                var pose = workshop.portal().pose();
                var boundsCenter = facet.min.add(facet.max).scale(0.5);
                var offset = boundsCenter.subtract(workshop.portal().blueprint().localCenter());
                centerRay.add(pose.worldVector(offset).toVector3f());
                // Use authored local axes on each face, including after a workshop object is rotated.
                var localUp = Math.abs(facet.normal.y) > 0.99 ? new Vec3(0, 0, -1) : new Vec3(0, 1, 0);
                var localRight = localUp.cross(facet.normal).normalize();
                localUp = facet.normal.cross(localRight);
                normal = pose.worldVector(facet.normal).toVector3f();
                horizontal = pose.worldVector(localRight).toVector3f();
                vertical = pose.worldVector(localUp).toVector3f();
                var half = facet.max.subtract(facet.min).scale(0.5);
                halfHeight = (float) (Math.abs(localUp.x) * half.x + Math.abs(localUp.y) * half.y + Math.abs(localUp.z) * half.z);
            }
            // Bobbing can translate the observer's model-view matrix. Project the physical
            // screen from that eye, then remove the translation from the fixed lens itself.
            var observerOffset = new Vector3f();
            if (parent == null || !parent.throughCamera()) {
                view.origin(observerOffset);
                if (parent != null) parent.sourceRotation().transformTranspose(observerOffset).mul(parent.sourceToDestinationScale());
            }
            centerRay.sub(observerOffset);
            boolean front = centerRay.dot(normal) <= 0;
            if (!front) horizontal.negate();
            // A camera ray (u, v, 1) must land at a fixed physical point on the display.
            float distance = Math.max(0.001F, centerRay.length());
            float lateral = halfHeight / (distance * (float)Math.tan(Math.toRadians(35)));
            var display = new Matrix3f().setColumn(0, new Vector3f(horizontal).mul(lateral))
                .setColumn(1, new Vector3f(vertical).mul(lateral)).setColumn(2, centerRay.div(distance));
            var project = display.mul(lens);
            var raster = new Matrix4f(parent == null ? projection : parent.projection()).translate(observerOffset).mul(new Matrix4f(project));
            // A fitted ellipse may have skew texture axes. Normals still require an orthonormal frame.
            if (front) normal.negate();
            vertical = new Vector3f(horizontal).cross(normal).normalize();
            var rotation = new Matrix3f().setColumn(0, horizontal).setColumn(1, vertical).setColumn(2, normal).mul(lens);
            if (parent != null) parent.sourceRotation().mul(rotation, rotation);
            var origin = camera.center();
            var pos = new Vec3d(origin.x, origin.y, origin.z);
            return new Destination(pos, pos, new Vec3d(-forward.x, -forward.y, -forward.z),
                parent == null ? 1 : parent.sourceToDestinationScale(), raster, rotation,
                parent == null ? project : parent.rasterBasis().mul(project, new Matrix3f()),
                new Matrix3f(view).mul(rotation), pos, false);
        }

        /**
         * A volume maps rigidly onto its destination box. From outside the box, the exact cut is per pixel at the
         * surface depth, and the plane only has to keep everything at or beyond the box's nearest corner, so it faces
         * the camera from there. From inside the box nothing is cut.
         */
        private static Destination volume(VolumePortal volume, Vec3d eye, Matrix4fc projectionView, Matrix4fc view) {
            var turn = volume.rotationMatrix();
            var back = turn.transpose(new org.joml.Matrix3d());
            var rotation = new Matrix3f((float) back.m00, (float) back.m01, (float) back.m02,
                (float) back.m10, (float) back.m11, (float) back.m12,
                (float) back.m20, (float) back.m21, (float) back.m22);
            var forward = view.positiveZ(new org.joml.Vector3f()).negate().normalize();
            var bounds = volume.volume().bounds();
            double nearest = Double.POSITIVE_INFINITY;
            for (int i = 0; i < 8; i++) {
                double x = (i & 1) == 0 ? bounds.minX : bounds.maxX;
                double y = (i & 2) == 0 ? bounds.minY : bounds.maxY;
                double z = (i & 4) == 0 ? bounds.minZ : bounds.maxZ;
                nearest = Math.min(nearest, (x - eye.x()) * forward.x + (y - eye.y()) * forward.y + (z - eye.z()) * forward.z);
            }
            nearest = Math.max(0, nearest);
            var plane = volume.toTarget(eye.x() + forward.x * nearest, eye.y() + forward.y * nearest,
                eye.z() + forward.z * nearest);
            var clip = turn.transform(new org.joml.Vector3d(-forward.x, -forward.y, -forward.z));
            var virtualEye = volume.toTarget(eye.x(), eye.y(), eye.z());
            var focus = volume.targetCenter();
            // Inside the box, as in a hollow house, the view starts at the eye as if standing at the destination.
            boolean depthClip = !bounds.contains(eye.x(), eye.y(), eye.z());
            return new Destination(new Vec3d(virtualEye.x, virtualEye.y, virtualEye.z), new Vec3d(plane.x, plane.y, plane.z),
                new Vec3d(clip.x, clip.y, clip.z), 1.0F, new Matrix4f(projectionView).mul(new Matrix4f(rotation)),
                rotation, rotation, new Matrix3f(view).mul(rotation), new Vec3d(focus.x, focus.y, focus.z), depthClip);
        }
    }
}
