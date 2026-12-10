package art.arcane.portalforge;

import art.arcane.optics.math.Vec3d;
import com.google.common.collect.ImmutableSet;
import com.mojang.logging.LogUtils;
import net.irisshaders.iris.gl.framebuffer.GlFramebuffer;
import net.irisshaders.iris.targets.RenderTargets;
import net.minecraft.client.Minecraft;
import net.minecraft.core.SectionPos;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.joml.AxisAngle4f;
import org.joml.FrustumIntersection;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.system.MemoryStack;
import org.slf4j.Logger;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.lwjgl.opengl.GL33C.*;

/** Writes the destination's resident near terrain into the main opaque Bliss G-buffer. */
public final class BlissPortalTerrain implements AutoCloseable {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final boolean PROBE = Boolean.getBoolean("optics.portal.terrainProbe");
    private static final boolean ROTOR_PROBE = Boolean.getBoolean("optics.portal.createProbe");
    private static final int[] TERRAIN_TARGETS = {1, 8, 15};

    private final PortalTerrainCache cache = new PortalTerrainCache();
    private final VoxyPortalTerrain voxy = new VoxyPortalTerrain();
    private final BlissPortalTranslucency translucency = new BlissPortalTranslucency();
    private final PortalShadowAtlas shadows = new PortalShadowAtlas();
    private RenderTargets targets;
    private GlFramebuffer framebuffer;
    private TerrainProgram terrain;
    private int clearProgram;
    private int clearView;
    private int clearVao;
    private int probeFrames;
    private int rotorProbeDraws;
    private int actorProbeDraws;
    private boolean failed;

    public void render(BlissPortalMask mask, Matrix4fc view, Matrix4fc projection, float scale, int jitterFrame, int frame,
                       float time, RenderTargets renderTargets, ImmutableSet<Integer> flipped, BlissPortalLighting lighting) {
        cache.collectChanges();
        translucency.beginFrame(frame);
        voxy.finish(frame);
        if (failed || mask.texture() == 0 || ClientPortalViews.sectionKeys().isEmpty()) {
            ClientPortalViews.demand(Set.of());
            return;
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
            try {
                cache.updateMeshes();
                if (cache.sections().isEmpty()) {
                    return;
                }
                prepare(renderTargets, flipped);
                framebuffer.bindAsDrawBuffer();
                int width = targets.getCurrentWidth();
                int height = targets.getCurrentHeight();
                glViewport(0, 0, width, height);
                glEnable(GL_SCISSOR_TEST);
                for (int i = 0; i < blending.length; i++) {
                    glDisablei(GL_BLEND, i);
                }
                glDisable(GL_CULL_FACE);
                glDisable(GL_STENCIL_TEST);
                glEnable(GL_DEPTH_TEST);
                glDepthMask(true);
                glBindSampler(1, 0);
                glBindTexture(GL_TEXTURE_2D, mask.texture());
                glActiveTexture(GL_TEXTURE0);
                glBindSampler(0, 0);
                var game = Minecraft.getInstance();
                glBindTexture(GL_TEXTURE_2D, game.getTextureManager().getTexture(InventoryMenu.BLOCK_ATLAS).getId());

                var eye = game.gameRenderer.getMainCamera().getPosition();
                var projectionView = new Matrix4f(projection).mul(view);
                var rootEye = new Vec3d(eye.x, eye.y, eye.z);
                float jitterX = BlissPortalMask.jitterX(jitterFrame, width);
                float jitterY = BlissPortalMask.jitterY(jitterFrame, height);
                int stamp = (frame & 0x3FFFFF) + 1;
                int nearDepth = renderTargets.getDepthTexture();
                Set<UUID> demand = new LinkedHashSet<>();
                int draws = 0;
                long motionTime = System.nanoTime();
                // Resolving a parent appends its children to the queue.
                for (int index = 0; index < mask.views().size(); index++) {
                    var candidate = mask.views().get(index);
                    if (candidate.path().repeated()) {
                        clearCycle(candidate);
                        lighting.black(candidate);
                        continue;
                    }
                    if (!hasCenter(candidate.root())) continue;
                    var path = Destination.of(candidate, rootEye, projectionView, view);
                    try (var viewStack = MemoryStack.stackPush()) {
                        draws += drawView(candidate, path, scale, jitterX, jitterY, motionTime, viewStack);
                    }
                    var environment = ClientPortalViews.environment(candidate.root().target().id());
                    if (environment != null) {
                        var state = environment.state();
                        var shadow = state.dimension().hasSkyLight()
                            ? shadows.request(candidate, path, state.sky().sunAngle()) : null;
                        lighting.ready(candidate, path, state, shadow);
                    }
                    int distance = voxy.render(mask, candidate, path, projection, view, frame, stamp, width, height,
                        nearDepth, scale, jitterX, jitterY);
                    if (distance != 0) lighting.voxyDistances(distance, stamp);
                    translucency.add(candidate, path, distance != 0 && voxy.supportsTranslucency());
                    mask.refine(candidate, path, nearDepth, distance, stamp, scale, jitterX, jitterY, time, demand,
                        link -> hasCenter(link) && ClientPortalViews.environment(link.target().id()) != null);
                }
                ClientPortalViews.demand(demand);
                lighting.shadowAtlas(shadows.render(mask, cache, voxy, frame, stack));
                lighting.publish(mask);
                if (PROBE && probeFrames++ % 60 == 0) {
                    inspect(mask, draws, scale);
                }
            } finally {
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
        translucency.render(mask, cache, voxy, projection, scale, jitterFrame, targets, lighting);
    }

    private int drawView(BlissPortalMask.View candidate, Destination path, float scale, float jitterX, float jitterY,
                         long motionTime, MemoryStack stack) {
        int draws = 0;
        var frustum = new FrustumIntersection(path.projection());
        glBeginConditionalRender(candidate.query(), GL_QUERY_WAIT);
        clearDepth(candidate);
        boolean bound = false;
        var dimension = candidate.root().target().opening().dimension();
        var plane = path.clipNormal();
        for (var entry : cache.sections().entrySet()) {
            var resident = entry.getValue();
            var mesh = resident.mesh();
            if ((mesh == null && resident.rotors().isEmpty()) || !entry.getKey().dimension().equals(dimension)) {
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
            if (distance + Math.min(0, 16 * plane.x()) + Math.min(0, 16 * plane.z()) > 0) {
                continue;
            }
            if (!bound) {
                bound = true;
                bindTerrain(candidate, path, scale, jitterX, jitterY, stack);
            }
            if (mesh != null) {
                glUniform1i(terrain.rotating(), 0);
                glUniform3f(terrain.sectionOffset(), x, y, z);
                glUniform4f(terrain.exitPlane(), (float) plane.x(), (float) plane.y(), (float) plane.z(), distance);
                draw(mesh);
                draws++;
            }
            if (!resident.rotors().isEmpty()) {
                var motion = ClientPortalViews.kinetics(entry.getKey());
                var game = Minecraft.getInstance();
                long tick = game.level.getGameTime();
                float partial = game.getFrameTime();
                glUniform1i(terrain.rotating(), 1);
                for (var rotor : resident.rotors()) {
                    if (drawRotor(rotor, motion.get(PortalKinetics.cell(rotor.position())), tick, partial,
                        x, y, z, plane, distance)) draws++;
                }
            }
        }
        var actors = ClientPortalActors.in(dimension);
        if (!actors.isEmpty()) {
            if (!bound) bindTerrain(candidate, path, scale, jitterX, jitterY, stack);
            draws += drawActors(actors, path, frustum, motionTime);
        }
        glEndConditionalRender();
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
    }

    private int drawActors(List<ClientPortalActors.Track> actors, Destination path, FrustumIntersection frustum,
                           long motionTime) {
        int draws = 0;
        var plane = path.clipNormal();
        var rotation = new AxisAngle4f();
        for (var track : actors) {
            var actor = cache.actor(track.shape());
            if (actor == null || actor.mesh == null) continue;
            var pose = track.interpolate(motionTime);
            var origin = pose.origin();
            float x = (float) (origin.x - path.eye().x());
            float y = (float) (origin.y - path.eye().y());
            float z = (float) (origin.z - path.eye().z());
            float distance = (float) ((origin.x - path.exit().x()) * plane.x()
                + (origin.y - path.exit().y()) * plane.y() + (origin.z - path.exit().z()) * plane.z());
            if (distance > actor.radius || !frustum.testSphere(x, y, z, actor.radius)) continue;
            rotation.set(pose.rotation()).normalize();
            glUniform1i(terrain.rotating(), actor.animated ? 2 : 1);
            if (actor.animated) {
                double radians = Math.toRadians(pose.wheelAngle() % 360.0);
                glUniform3f(terrain.wheel(), (float) Math.sin(radians), (float) Math.cos(radians) - 1,
                    PortalBogeyMotion.beltPhase(pose.wheelAngle()));
            }
            glUniform4f(terrain.rotor(), rotation.x, rotation.y, rotation.z, rotation.angle);
            glUniform2f(terrain.rotorLight(), (pose.light() & 15) * 16, (pose.light() >>> 4) * 16);
            glUniform3f(terrain.sectionOffset(), x, y, z);
            glUniform4f(terrain.exitPlane(), (float) plane.x(), (float) plane.y(), (float) plane.z(), distance);
            draw(actor.mesh);
            draws++;
            if (ROTOR_PROBE && actorProbeDraws++ % 59 == 0) {
                LOGGER.info("Optics Create contraption probe entity={} dimension={} origin={} rotation={} animated={} wheel={} uploads={}",
                    pose.entity(), pose.dimension(), origin, rotation, actor.animated, pose.wheelAngle(), cache.uploads());
            }
        }
        return draws;
    }

    private boolean drawRotor(PortalTerrainMesh.Rotor rotor, PortalKinetics.Motion motion, long tick, float partial,
                              float x, float y, float z, Vec3d plane, float distance) {
        var mesh = cache.rotor(rotor.state());
        if (mesh == null) return false;
        boolean sampled = motion != null && motion.state() == Block.getId(rotor.state());
        float angle = sampled ? motion.angle(tick, partial) : 0;
        var axis = rotor.state().getValue(BlockStateProperties.AXIS);
        var pos = rotor.position();
        float dx = pos.getX() + 0.5F, dy = pos.getY() + 0.5F, dz = pos.getZ() + 0.5F;
        glUniform4f(terrain.rotor(), axis.choose(1, 0, 0), axis.choose(0, 1, 0), axis.choose(0, 0, 1), angle);
        glUniform2f(terrain.rotorLight(), (rotor.light() & 15) * 16, (rotor.light() >>> 4) * 16);
        glUniform3f(terrain.sectionOffset(), x + dx, y + dy, z + dz);
        glUniform4f(terrain.exitPlane(), (float) plane.x(), (float) plane.y(), (float) plane.z(),
            (float) (distance + dx * plane.x() + dy * plane.y() + dz * plane.z()));
        draw(mesh);
        if (ROTOR_PROBE && rotorProbeDraws++ % 60 == 0) {
            LOGGER.info("Optics Create probe block={} speed={} angle={} uploads={}", rotor.state().getBlock(),
                sampled ? motion.speed() : 0.0F, angle, cache.uploads());
        }
        return true;
    }

    private static void draw(PortalTerrainCache.GpuMesh mesh) {
        glBindVertexArray(mesh.vao());
        glDrawElements(GL_TRIANGLES, mesh.indices(), GL_UNSIGNED_INT, 0L);
    }

    private boolean hasCenter(PortalViews.Root link) {
        var target = link.target().opening();
        return cache.sections().containsKey(new PortalSection.Key(target.dimension(), SectionPos.asLong(target.origin())));
    }

    private void clearCycle(BlissPortalMask.View candidate) {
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
        if (terrain == null) {
            int id = BlissPortalMask.link("terrain.vert", "terrain.frag");
            terrain = new TerrainProgram(id, glGetUniformLocation(id, "viewId"), glGetUniformLocation(id, "destinationProjection"),
                glGetUniformLocation(id, "sourceRotation"), glGetUniformLocation(id, "viewRotation"),
                glGetUniformLocation(id, "sectionOffset"), glGetUniformLocation(id, "exitPlane"),
                glGetUniformLocation(id, "renderScale"), glGetUniformLocation(id, "jitter"), glGetUniformLocation(id, "rotating"),
                glGetUniformLocation(id, "rotor"), glGetUniformLocation(id, "rotorLight"), glGetUniformLocation(id, "wheel"));
            glUseProgram(id);
            glUniform1i(glGetUniformLocation(id, "owners"), 1);
            glUniform1i(glGetUniformLocation(id, "blockAtlas"), 0);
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
            if (mask.views().size() > 1) {
                var path = mask.probeViewAt((int) (targets.getCurrentWidth() * scale / 2),
                    (int) (targets.getCurrentHeight() * scale / 2), stack);
                if (path != null) {
                    LOGGER.info("Optics nested portal probe depth={} cycle={} gl={}", path.path().depth(),
                        path.path().repeated(), glGetError());
                }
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
        shadows.close();
        translucency.close();
        voxy.close();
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
                                  int sectionOffset, int exitPlane, int scale, int jitter, int rotating, int rotor, int rotorLight,
                                  int wheel) {}

    record Destination(Vec3d eye, Vec3d exit, Vec3d clipNormal, float sourceToDestinationScale, Matrix4f projection,
                               Matrix3f sourceRotation, Matrix3f viewRotation) {
        static Destination of(BlissPortalMask.View candidate, Vec3d rootEye, Matrix4fc projectionView, Matrix4fc view) {
            var root = candidate.root();
            var parent = candidate.parentScene();
            var eye = parent == null ? rootEye : parent.eye();
            var source = root.source().opening().definition(root.source().id(), root.target().id());
            var target = root.target().opening().definition(root.target().id(), root.source().id());
            boolean front = candidate.path().front();
            var toward = source.toward(target, front);
            var inverse = toward.inverse();
            var x = inverse.direction(new Vec3d(1, 0, 0));
            var y = inverse.direction(new Vec3d(0, 1, 0));
            var z = inverse.direction(new Vec3d(0, 0, 1));
            var rotation = new Matrix3f((float) x.x(), (float) x.y(), (float) x.z(), (float) y.x(), (float) y.y(),
                (float) y.z(), (float) z.x(), (float) z.y(), (float) z.z());
            float scale = (float) toward.scale();
            if (parent != null) {
                parent.sourceRotation().mul(rotation, rotation);
                scale *= parent.sourceToDestinationScale();
            }
            var targetDirection = root.target().opening().facing();
            int sign = front ? 1 : -1;
            var clip = new Vec3d(sign * targetDirection.getStepX(), 0, sign * targetDirection.getStepZ());
            return new Destination(toward.point(eye), target.origin(), clip, scale,
                new Matrix4f(projectionView).mul(new Matrix4f(rotation)).scale(1.0F / scale),
                rotation, new Matrix3f(view).mul(rotation));
        }
    }
}
