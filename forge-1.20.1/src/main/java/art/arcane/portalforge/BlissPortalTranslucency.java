package art.arcane.portalforge;

import com.mojang.logging.LogUtils;
import net.irisshaders.iris.targets.RenderTargets;
import net.minecraft.client.Minecraft;
import net.minecraft.core.SectionPos;
import net.minecraft.world.inventory.InventoryMenu;
import org.joml.FrustumIntersection;
import org.joml.Matrix4fc;
import org.lwjgl.system.MemoryStack;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.lwjgl.opengl.GL45C.*;

/** Accumulates destination glass and water after Iris snapshots opaque depth. */
final class BlissPortalTranslucency implements AutoCloseable {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int TEXTURE_COUNT = 8;
    private static final int[] FLAGS = {GL_DEPTH_TEST, GL_CULL_FACE, GL_STENCIL_TEST, GL_SCISSOR_TEST};
    private final List<View> views = new ArrayList<>();
    private int framebuffer;
    private int opticalDepth;
    private int scattering;
    private int cropFramebuffer, cropOptical, cropScattering, cropWidth, cropHeight;
    private int resolve, resolveCoordinates, cropIdleFrames, idleFrames;
    private int clearVao;
    private int frame;
    private int width;
    private int height;
    private Program program;
    private boolean failed;

    void beginFrame(int frame) {
        long bytes = framebuffer == 0 ? 0 : (long) width * height * 24;
        long cropped = (long) cropWidth * cropHeight * 24;
        PortalLoadTrace.add(PortalLoadTrace.Field.residentBytes, bytes + cropped);
        if (framebuffer != 0 && ++idleFrames >= PortalFrameCache.idleLimit(bytes)) releaseTargets();
        if (cropFramebuffer != 0 && ++cropIdleFrames >= PortalFrameCache.idleLimit(cropped)) {
            releaseCrop();
            cropWidth = cropHeight = 0;
        }
        this.frame = frame;
        views.clear();
    }

    void add(BlissPortalMask.View aperture, BlissPortalTerrain.Destination destination, boolean hasLod, boolean capture) {
        views.add(new View(aperture, destination, hasLod, capture));
    }

    void render(BlissPortalMask mask, PortalTerrainCache cache, VoxyPortalTerrain voxy, Matrix4fc projection,
                float scale, int jitterFrame, RenderTargets targets, BlissPortalLighting lighting) {
        if (failed || views.isEmpty()) return;
        var meshes = cache.translucents();
        var batches = new ArrayList<Batch>();
        for (var view : views) {
            var draws = draws(view, meshes);
            if (!draws.isEmpty() || view.hasLod()) batches.add(new Batch(view, draws));
        }
        if (batches.isEmpty()) return;
        idleFrames = 0;

        try (var state = new DrawState()) {
            if ((framebuffer == 0 || width != targets.getCurrentWidth() || height != targets.getCurrentHeight())
                && !PortalFrameBudget.FRAME.run(PortalFrameBudget.Work.TRANSLUCENT,
                    () -> prepare(targets.getCurrentWidth(), targets.getCurrentHeight()))) return;
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
            glViewport(0, 0, width, height);
            glDisable(GL_DEPTH_TEST);
            glDisable(GL_CULL_FACE);
            glDisable(GL_STENCIL_TEST);
            glEnable(GL_SCISSOR_TEST);
            for (int i = 0; i < 2; i++) {
                glColorMaski(i, true, true, true, true);
                glDisablei(GL_BLEND, i);
            }
            glUseProgram(program.id());
            glUniform1ui(program.owner(), 0);
            glBindVertexArray(clearVao);
            // The root's occlusion query gates clears as well as its destination draws.
            for (var aperture : mask.views()) {
                if (aperture.parentScene() != null) continue;
                scissor(aperture.bounds());
                glBeginConditionalRender(aperture.query(), GL_QUERY_WAIT);
                glDrawArrays(GL_TRIANGLES, 0, 3);
                glEndConditionalRender();
            }
            for (int i = 0; i < 2; i++) {
                glEnablei(GL_BLEND, i);
                glBlendEquationi(i, GL_FUNC_ADD);
                glBlendFunci(i, GL_ONE, GL_ONE);
            }
            bind(0, Minecraft.getInstance().getTextureManager().getTexture(InventoryMenu.BLOCK_ATLAS).getId());
            bind(1, mask.texture());
            int opaqueDepth = targets.getDepthTextureNoTranslucents().getTextureId();
            int lodDistances = BlissPortalLighting.lodDistanceTexture();
            int contexts = BlissPortalLighting.contextTexture();
            bind(2, opaqueDepth);
            bind(3, lodDistances);
            bind(4, contexts);
            bind(5, mask.entryDepth());
            glUniform2f(program.depthProjection(), projection.m22(), projection.m32());
            glUniform1i(program.lodStamp(), BlissPortalLighting.lodDistanceStamp());
            glUniform1f(program.scale(), scale);
            float jitterX = BlissPortalMask.jitterX(jitterFrame,width), jitterY = BlissPortalMask.jitterY(jitterFrame,height);
            var matrix = state.stack.mallocFloat(16);
            for (var batch : batches) {
                var aperture = batch.view().aperture();
                var path = batch.view().destination();
                bind(6, mask.childSurfaceDepth(aperture));
                if (path.depthClip()) bind(5, mask.surfaceDepth(aperture));
                boolean reduced = batch.view().capture() && aperture.quality().density() < 1
                    && (!batch.view().hasLod() || voxy.supportsCroppedTranslucency());
                var requested = reduced ? PortalCrop.forView(aperture, aperture.quality().density(), width, height) : null;
                if (requested != null && (requested.width() > cropWidth || requested.height() > cropHeight))
                    reduced = PortalFrameBudget.FRAME.run(PortalFrameBudget.Work.TRANSLUCENT, () -> allocateCrop(requested));
                var crop = reduced ? requested : null;
                if (reduced) beginCrop(crop, state.stack);
                else scissor(aperture.bounds());
                glUseProgram(program.id());
                boolean stable = crop != null && crop.stable();
                glUniform2f(program.jitter(),stable ? 0 : jitterX,stable ? 0 : jitterY);
                if (crop != null) crop.sourceCoordinates(program.sourceCoordinates());
                else glUniform4f(program.sourceCoordinates(), 0, 0, 1, 1);
                glUniform1ui(program.owner(), aperture.id());
                glUniformMatrix4fv(program.projection(), false, path.projection().get(matrix));
                glUniform1i(program.mirrored(), path.reversesWinding() ? 1 : 0);
                glUniform1i(program.depthClip(), path.depthClip() ? 1 : 0);
                var normal = path.clipNormal();
                glBeginConditionalRender(aperture.query(), GL_QUERY_WAIT);
                try {
                    for (var draw : batch.draws()) {
                        var rotation = draw.rotation();
                        ClientShips.Cut.apply(program.cut(), draw.cut(), path.eye().x() + draw.x(), path.eye().y() + draw.y(), path.eye().z() + draw.z());
                        glUniform4f(program.rotor(), rotation.x, rotation.y, rotation.z, rotation.angle);
                        glUniform3f(program.offset(), draw.x(), draw.y(), draw.z());
                        glUniform4f(program.exit(), (float) normal.x(), (float) normal.y(), (float) normal.z(), draw.exit());
                        draw.mesh().drawWithoutCamera(aperture.root().cameraBlock());
                    }
                } finally {
                    glEndConditionalRender();
                }
                if (batch.view().hasLod()) {
                    voxy.renderTranslucent(aperture.path().key(), frame, crop == null ? framebuffer : cropFramebuffer, opaqueDepth, lodDistances, contexts,
                        projection.m22(), cache.nearCoverage(aperture.root().target().opening().dimension()), crop);
                }
                if (reduced) resolveCrop(crop);
            }
            lighting.translucentLayers(opticalDepth, scattering);
        } catch (IllegalStateException failure) {
            failed = true;
            close();
            LOGGER.error("Could not draw the AuramBliss portal translucent layers", failure);
        }
    }

    private void allocateCrop(PortalCrop crop) {
        releaseCrop();
        cropWidth = Math.max(cropWidth, (crop.width() + 31) & ~31);
        cropHeight = Math.max(cropHeight, (crop.height() + 31) & ~31);
        cropOptical = texture(GL_RGBA32F, cropWidth, cropHeight);
        cropScattering = texture(GL_RGBA16F, cropWidth, cropHeight);
        cropFramebuffer = opticalFramebuffer(cropOptical, cropScattering);
    }

    private void beginCrop(PortalCrop crop, MemoryStack stack) {
        cropIdleFrames = 0;
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, cropFramebuffer);
        crop.viewport(width, height);
        var zero = stack.floats(0, 0, 0, 0);
        glClearBufferfv(GL_COLOR, 0, zero);
        glClearBufferfv(GL_COLOR, 1, zero);
    }

    void warmup() {
        prepareProgram();
        if (resolve == 0) {
            resolve = BlissPortalMask.link("terrain_depth.vert", "capture_optical_resolve.frag");
            glUseProgram(resolve);
            glUniform1i(glGetUniformLocation(resolve, "owners"), 1);
            glUniform1i(glGetUniformLocation(resolve, "optical"), 6);
            glUniform1i(glGetUniformLocation(resolve, "scatter"), 7);
            resolveCoordinates = glGetUniformLocation(resolve, "sourceCoordinates");
        }
    }

    private void resolveCrop(PortalCrop crop) {
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
        glViewport(0, 0, width, height);
        scissor(crop.bounds());
        glUseProgram(resolve);
        crop.sourceCoordinates(resolveCoordinates);
        bind(6, cropOptical);
        bind(7, cropScattering);
        glBindVertexArray(clearVao);
        glDrawArrays(GL_TRIANGLES, 0, 3);
    }

    private void releaseCrop() {
        glDeleteFramebuffers(cropFramebuffer);
        glDeleteTextures(cropOptical);
        glDeleteTextures(cropScattering);
        cropFramebuffer = cropOptical = cropScattering = 0;
    }

    private static List<Draw> draws(View view, Map<PortalSection.Key, PortalTerrainCache.GpuMesh> meshes) {
        if (meshes.isEmpty()) return List.of();
        var dimension = view.aperture().root().target().opening().dimension();
        var path = view.destination();
        var frustum = new FrustumIntersection(path.projection());
        var normal = path.clipNormal();
        var result = new ArrayList<Draw>();
        for (var entry : meshes.entrySet()) {
            var carrier = ClientShips.hull(entry.getKey().dimension(), dimension);
            if (carrier == null && !entry.getKey().dimension().equals(dimension)) continue;
            var section = SectionPos.of(entry.getKey().section());
            var block = new art.arcane.optics.math.Vec3d(section.minBlockX(), section.minBlockY(), section.minBlockZ());
            for (var hull : ClientShips.pieces(carrier)) {
                var corner = hull == null ? block : hull.point(block);
                var offset = corner.subtract(path.eye());
                float x = (float) offset.x(), y = (float) offset.y(), z = (float) offset.z();
                if (hull == null ? !frustum.testAab(x, y, z, x + 16, y + 16, z + 16) : !frustum.testSphere(x, y, z, 29)) continue;
                float exit = (float) corner.subtract(path.exit()).dot(normal);
                if (hull == null ? exit + Math.min(0, 16 * normal.x()) + Math.min(0, 16 * normal.y()) + Math.min(0, 16 * normal.z()) > 0 : exit > 29) continue;
                result.add(new Draw(entry.getValue(), x, y, z, exit, hull == null ? IDENTITY : hull.rotation(), hull == null ? null : hull.cut()));
            }
        }
        return result;
    }

    private void prepareProgram() {
        if (program == null) {
            int id = BlissPortalMask.link("translucent.vert", "translucent.frag");
            program = new Program(id, glGetUniformLocation(id, "destinationProjection"), glGetUniformLocation(id, "sectionOffset"),
                glGetUniformLocation(id, "exitPlane"), glGetUniformLocation(id, "renderScale"), glGetUniformLocation(id, "jitter"),
                glGetUniformLocation(id, "viewId"), glGetUniformLocation(id, "lodStamp"), glGetUniformLocation(id, "mirrored"),
                glGetUniformLocation(id, "depthProjection"), glGetUniformLocation(id, "depthClip"), glGetUniformLocation(id, "sourceCoordinates"),
                glGetUniformLocation(id, "rotor"), glGetUniformLocation(id, "vesselCut"));
            glUseProgram(id);
            String[] samplers = {"blockAtlas", "owners", "opaqueDepth", "lodDistances", "contexts", "entryDepth", "childSurface"};
            for (int i = 0; i < samplers.length; i++) glUniform1i(glGetUniformLocation(id, samplers[i]), i);
            clearVao = glGenVertexArrays();
        }
    }

    private void prepare(int width, int height) {
        releaseTargets();
        this.width = width;
        this.height = height;
        opticalDepth = texture(GL_RGBA32F, width, height);
        scattering = texture(GL_RGBA16F, width, height);
        framebuffer = opticalFramebuffer(opticalDepth, scattering);
    }

    private static int opticalFramebuffer(int opticalDepth, int scattering) {
        int framebuffer = glCreateFramebuffers();
        glNamedFramebufferTexture(framebuffer, GL_COLOR_ATTACHMENT0, opticalDepth, 0);
        glNamedFramebufferTexture(framebuffer, GL_COLOR_ATTACHMENT1, scattering, 0);
        glNamedFramebufferDrawBuffers(framebuffer, new int[]{GL_COLOR_ATTACHMENT0, GL_COLOR_ATTACHMENT1});
        int status = glCheckNamedFramebufferStatus(framebuffer, GL_FRAMEBUFFER);
        if (status != GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("Portal translucent framebuffer status 0x" + Integer.toHexString(status));
        }
        return framebuffer;
    }

    private static int texture(int format, int width, int height) {
        int id = glCreateTextures(GL_TEXTURE_2D);
        glTextureStorage2D(id, 1, format, width, height);
        glTextureParameteri(id, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTextureParameteri(id, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        return id;
    }

    private static void scissor(BlissPortalMask.Bounds bounds) {
        glScissor(bounds.x(), bounds.y(), bounds.width(), bounds.height());
    }

    private static void bind(int unit, int texture) {
        glActiveTexture(GL_TEXTURE0 + unit);
        glBindTexture(GL_TEXTURE_2D, texture);
        glBindSampler(unit, 0);
    }

    private void releaseTargets() {
        glDeleteFramebuffers(framebuffer);
        glDeleteTextures(opticalDepth);
        glDeleteTextures(scattering);
        framebuffer = opticalDepth = scattering = 0;
    }

    @Override
    public void close() {
        views.clear();
        releaseTargets();
        releaseCrop();
        cropWidth = cropHeight = 0;
        glDeleteProgram(resolve);
        resolve = 0;
        glDeleteVertexArrays(clearVao);
        clearVao = 0;
        if (program != null) {
            glDeleteProgram(program.id());
            program = null;
        }
    }

    private record View(BlissPortalMask.View aperture, BlissPortalTerrain.Destination destination, boolean hasLod, boolean capture) {}
    private static final org.joml.AxisAngle4f IDENTITY = new org.joml.AxisAngle4f();
    private record Draw(PortalTerrainCache.GpuMesh mesh, float x, float y, float z, float exit, org.joml.AxisAngle4f rotation, ClientShips.Cut cut) {}
    private record Batch(View view, List<Draw> draws) {}
    private record Program(int id, int projection, int offset, int exit, int scale, int jitter, int owner, int lodStamp,
                           int mirrored, int depthProjection, int depthClip, int sourceCoordinates, int rotor, int cut) {}

    private static final class DrawState implements AutoCloseable {
        private final MemoryStack stack = MemoryStack.stackPush();
        private final java.nio.IntBuffer viewport = stack.mallocInt(4);
        private final java.nio.IntBuffer scissor = stack.mallocInt(4);
        private final java.nio.ByteBuffer masks = stack.malloc(8);
        private final int framebuffer = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        private final int program = glGetInteger(GL_CURRENT_PROGRAM);
        private final int vao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
        private final int active = glGetInteger(GL_ACTIVE_TEXTURE);
        private final int[] textures = new int[TEXTURE_COUNT], samplers = new int[TEXTURE_COUNT];
        private final boolean[] flags = new boolean[FLAGS.length];
        private final Blend[] blends = new Blend[2];

        DrawState() {
            glGetIntegerv(GL_VIEWPORT, viewport);
            glGetIntegerv(GL_SCISSOR_BOX, scissor);
            for (int i = 0; i < FLAGS.length; i++) flags[i] = glIsEnabled(FLAGS[i]);
            for (int i = 0; i < blends.length; i++) {
                masks.position(i * 4);
                glGetBooleani_v(GL_COLOR_WRITEMASK, i, masks);
                blends[i] = Blend.capture(i);
            }
            masks.rewind();
            for (int i = 0; i < TEXTURE_COUNT; i++) {
                glActiveTexture(GL_TEXTURE0 + i);
                textures[i] = glGetInteger(GL_TEXTURE_BINDING_2D);
                samplers[i] = glGetInteger(GL_SAMPLER_BINDING);
            }
        }

        @Override
        public void close() {
            try {
                for (int i = 0; i < TEXTURE_COUNT; i++) {
                    glActiveTexture(GL_TEXTURE0 + i);
                    glBindTexture(GL_TEXTURE_2D, textures[i]);
                    glBindSampler(i, samplers[i]);
                }
                glActiveTexture(active);
                glBindVertexArray(vao);
                glUseProgram(program);
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
                glViewport(viewport.get(0), viewport.get(1), viewport.get(2), viewport.get(3));
                glScissor(scissor.get(0), scissor.get(1), scissor.get(2), scissor.get(3));
                for (int i = 0; i < FLAGS.length; i++) {
                    if (flags[i]) glEnable(FLAGS[i]); else glDisable(FLAGS[i]);
                }
                for (int i = 0; i < blends.length; i++) {
                    int offset = 4 * i;
                    glColorMaski(i, masks.get(offset) != 0, masks.get(offset + 1) != 0,
                        masks.get(offset + 2) != 0, masks.get(offset + 3) != 0);
                    blends[i].restore(i);
                }
            } finally {
                stack.close();
            }
        }
    }

    private record Blend(boolean enabled, int equation, int alphaEquation, int src, int dst, int srcAlpha, int dstAlpha) {
        static Blend capture(int index) {
            return new Blend(glIsEnabledi(GL_BLEND, index), glGetIntegeri(GL_BLEND_EQUATION_RGB, index),
                glGetIntegeri(GL_BLEND_EQUATION_ALPHA, index), glGetIntegeri(GL_BLEND_SRC_RGB, index),
                glGetIntegeri(GL_BLEND_DST_RGB, index), glGetIntegeri(GL_BLEND_SRC_ALPHA, index), glGetIntegeri(GL_BLEND_DST_ALPHA, index));
        }

        void restore(int index) {
            glBlendEquationSeparatei(index, equation, alphaEquation);
            glBlendFuncSeparatei(index, src, dst, srcAlpha, dstAlpha);
            if (enabled) glEnablei(GL_BLEND, index); else glDisablei(GL_BLEND, index);
        }
    }
}
