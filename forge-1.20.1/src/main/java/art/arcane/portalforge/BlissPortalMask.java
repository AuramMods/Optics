package art.arcane.portalforge;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.opengl.GL33C.*;

/** The nearest visible aperture in the main view at each internal render pixel. Zero is the local scene. */
public final class BlissPortalMask implements AutoCloseable {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final boolean READBACK_PROBE = Boolean.getBoolean("optics.portal.maskProbe");
    private static final float WISP_BLOCKS = 0.16F;
    private static final int[] TAA_X = {1, -1, 5, -3, -5, -7, 3, 7};
    private static final int[] TAA_Y = {-3, 3, -5, 1, 5, -1, 7, 7};

    private int program;
    private int vao;
    private int framebuffer;
    private int owners;
    private int entryDepth;
    private int width;
    private int height;
    private Uniforms uniforms;
    private boolean failed;
    private int activeApertures;
    private int probeFrames;

    public boolean pending() {
        var level = Minecraft.getInstance().level;
        if (!failed && level != null && !ClientPortalViews.roots(level.dimension().location()).isEmpty()) {
            return true;
        }
        activeApertures = 0;
        return false;
    }

    public void draw(Matrix4fc view, Matrix4fc projection, int localDepth, int width, int height,
                     float scale, int jitterFrame, float time) {
        var game = Minecraft.getInstance();
        activeApertures = 0;
        if (game.level == null || failed) {
            return;
        }
        var roots = ClientPortalViews.roots(game.level.dimension().location());
        if (roots.isEmpty()) {
            return;
        }
        var viewProjection = new Matrix4f(projection).mul(view);
        var frustum = new FrustumIntersection(viewProjection);
        Vec3 eye = game.gameRenderer.getMainCamera().getPosition();
        List<Aperture> apertures = new ArrayList<>(roots.size());
        for (int i = 0; i < roots.size(); i++) {
            Aperture aperture = Aperture.of(roots.get(i), eye, i + 1);
            if (aperture.intersects(frustum)) {
                apertures.add(aperture);
            }
        }
        if (apertures.isEmpty()) {
            return;
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            var viewport = stack.mallocInt(4);
            var colorMask = stack.malloc(4);
            glGetIntegerv(GL_VIEWPORT, viewport);
            glGetBooleanv(GL_COLOR_WRITEMASK, colorMask);
            int previousDraw = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
            int previousRead = glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
            int previousVao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
            int previousProgram = glGetInteger(GL_CURRENT_PROGRAM);
            int previousRenderbuffer = glGetInteger(GL_RENDERBUFFER_BINDING);
            int previousUnpackBuffer = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
            int activeTexture = glGetInteger(GL_ACTIVE_TEXTURE);
            int depthFunc = glGetInteger(GL_DEPTH_FUNC);
            boolean depthMask = glGetBoolean(GL_DEPTH_WRITEMASK);
            boolean depthTest = glIsEnabled(GL_DEPTH_TEST);
            boolean scissor = glIsEnabled(GL_SCISSOR_TEST);
            boolean blend = glIsEnabled(GL_BLEND);
            boolean cull = glIsEnabled(GL_CULL_FACE);
            boolean stencil = glIsEnabled(GL_STENCIL_TEST);
            glActiveTexture(GL_TEXTURE0);
            int previousTexture = glGetInteger(GL_TEXTURE_BINDING_2D);
            int previousSampler = glGetInteger(GL_SAMPLER_BINDING);
            try {
                prepare(width, height);
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
                glViewport(0, 0, width, height);
                glDisable(GL_SCISSOR_TEST);
                glDisable(GL_BLEND);
                glDisable(GL_CULL_FACE);
                glDisable(GL_STENCIL_TEST);
                glEnable(GL_DEPTH_TEST);
                glDepthFunc(GL_LESS);
                glDepthMask(true);
                glColorMask(true, true, true, true);
                glClearBufferuiv(GL_COLOR, 0, stack.ints(0, 0, 0, 0));
                glClearBufferfv(GL_DEPTH, 0, stack.floats(1.0F));
                glBindVertexArray(vao);
                glBindSampler(0, 0);
                glBindTexture(GL_TEXTURE_2D, localDepth);
                glUseProgram(program);
                glUniform1i(uniforms.localDepth(), 0);
                glUniformMatrix4fv(uniforms.viewProjection(), false, viewProjection.get(stack.mallocFloat(16)));
                glUniform1f(uniforms.scale(), scale);
                glUniform1f(uniforms.time(), time);
                glUniform2f(uniforms.jitter(), jitterFrame < 0 ? 0.0F : TAA_X[jitterFrame] / (8.0F * width),
                    jitterFrame < 0 ? 0.0F : TAA_Y[jitterFrame] / (8.0F * height));
                for (Aperture aperture : apertures) {
                    aperture.draw(uniforms);
                }
                activeApertures = apertures.size();
                if (READBACK_PROBE && probeFrames++ % 60 == 0) {
                    inspectMask(width, height);
                }
            } finally {
                glBindTexture(GL_TEXTURE_2D, previousTexture);
                glBindSampler(0, previousSampler);
                glActiveTexture(activeTexture);
                glUseProgram(previousProgram);
                glBindVertexArray(previousVao);
                glBindRenderbuffer(GL_RENDERBUFFER, previousRenderbuffer);
                glBindBuffer(GL_PIXEL_UNPACK_BUFFER, previousUnpackBuffer);
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER, previousDraw);
                glBindFramebuffer(GL_READ_FRAMEBUFFER, previousRead);
                glViewport(viewport.get(0), viewport.get(1), viewport.get(2), viewport.get(3));
                glColorMask(colorMask.get(0) != 0, colorMask.get(1) != 0, colorMask.get(2) != 0, colorMask.get(3) != 0);
                glDepthMask(depthMask);
                glDepthFunc(depthFunc);
                enable(GL_DEPTH_TEST, depthTest);
                enable(GL_SCISSOR_TEST, scissor);
                enable(GL_BLEND, blend);
                enable(GL_CULL_FACE, cull);
                enable(GL_STENCIL_TEST, stencil);
            }
        } catch (IllegalStateException failure) {
            failed = true;
            close();
            LOGGER.error("Could not render the AuramBliss portal aperture mask", failure);
        }
    }

    public int texture() {
        return activeApertures == 0 ? 0 : owners;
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
                activeApertures, covered, hash, glGetError());
        } finally {
            glBindBuffer(GL_PIXEL_PACK_BUFFER, previousPackBuffer);
            glPixelStorei(GL_PACK_ROW_LENGTH, rowLength);
            glPixelStorei(GL_PACK_SKIP_ROWS, skipRows);
            glPixelStorei(GL_PACK_SKIP_PIXELS, skipPixels);
            glPixelStorei(GL_PACK_ALIGNMENT, alignment);
            MemoryUtil.memFree(values);
        }
    }

    private void prepare(int width, int height) {
        if (program == 0) {
            program = link();
            uniforms = new Uniforms(location("localDepth"), location("viewProjection"), location("center"),
                location("tangent"), location("halfSize"), location("amplitude"), location("renderScale"),
                location("jitter"), location("time"), location("seed"), location("viewId"));
            vao = glGenVertexArrays();
            framebuffer = glGenFramebuffers();
            owners = glGenTextures();
            entryDepth = glGenRenderbuffers();
        }
        if (this.width == width && this.height == height) {
            return;
        }
        glBindTexture(GL_TEXTURE_2D, owners);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_R32UI, width, height, 0, GL_RED_INTEGER, GL_UNSIGNED_INT, 0L);
        glBindRenderbuffer(GL_RENDERBUFFER, entryDepth);
        glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT24, width, height);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
        glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, owners, 0);
        glFramebufferRenderbuffer(GL_DRAW_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, entryDepth);
        int status = glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER);
        if (status != GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("Portal aperture framebuffer status 0x" + Integer.toHexString(status));
        }
        this.width = width;
        this.height = height;
        LOGGER.debug("Allocated {} × {} AuramBliss aperture mask", width, height);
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

    @Override
    public void close() {
        if (program != 0) {
            glDeleteRenderbuffers(entryDepth);
            glDeleteTextures(owners);
            glDeleteFramebuffers(framebuffer);
            glDeleteVertexArrays(vao);
            glDeleteProgram(program);
            program = 0;
        }
        width = 0;
        height = 0;
        activeApertures = 0;
    }

    private static int link() {
        int vertex = compile(GL_VERTEX_SHADER, "aperture.vert");
        int fragment = 0;
        int program = 0;
        try {
            fragment = compile(GL_FRAGMENT_SHADER, "aperture.frag");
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
            if (fragment != 0) {
                glDeleteShader(fragment);
            }
        }
    }

    private static int compile(int type, String name) {
        try (InputStream stream = BlissPortalMask.class.getResourceAsStream("/assets/optics_portals/shaders/" + name)) {
            if (stream == null) {
                throw new IllegalStateException("Missing portal shader " + name);
            }
            String source = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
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

    private record Uniforms(int localDepth, int viewProjection, int center, int tangent, int halfSize,
                            int amplitude, int scale, int jitter, int time, int seed, int viewId) {}

    private record Aperture(float x, float y, float z, boolean alongX, float halfWidth, float halfHeight,
                            float amplitude, float seed, int id) {
        static Aperture of(PortalViews.Root root, Vec3 eye, int id) {
            var opening = root.source().opening();
            var origin = opening.origin();
            boolean alongX = opening.facing().getStepZ() != 0;
            float halfWidth = opening.width() * 0.5F;
            float halfHeight = opening.height() * 0.5F;
            return new Aperture((float) (origin.getX() + (alongX ? halfWidth : 0.5F) - eye.x),
                (float) (origin.getY() + halfHeight - eye.y),
                (float) (origin.getZ() + (alongX ? 0.5F : halfWidth) - eye.z),
                alongX, halfWidth, halfHeight, root.wispy() ? WISP_BLOCKS : 0.0F,
                (root.source().id().hashCode() & 0xFFFF) / 169.0F, id);
        }

        boolean intersects(FrustumIntersection frustum) {
            float padding = amplitude + 0.01F;
            float dx = (alongX ? halfWidth : 0.0F) + padding;
            float dy = halfHeight + padding;
            float dz = (alongX ? 0.0F : halfWidth) + padding;
            return frustum.testAab(x - dx, y - dy, z - dz, x + dx, y + dy, z + dz);
        }

        void draw(Uniforms uniforms) {
            glUniform3f(uniforms.center(), x, y, z);
            glUniform3f(uniforms.tangent(), alongX ? 1.0F : 0.0F, 0.0F, alongX ? 0.0F : 1.0F);
            glUniform2f(uniforms.halfSize(), halfWidth, halfHeight);
            glUniform1f(uniforms.amplitude(), amplitude);
            glUniform1f(uniforms.seed(), seed);
            glUniform1ui(uniforms.viewId(), id);
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        }
    }
}
