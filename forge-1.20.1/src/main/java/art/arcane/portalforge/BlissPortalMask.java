package art.arcane.portalforge;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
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
    private final ArrayList<View> visibleCandidates = new ArrayList<>();
    private final ArrayList<Integer> queries = new ArrayList<>();
    private int probeFrames;

    public boolean pending() {
        var level = Minecraft.getInstance().level;
        if (!failed && level != null && !ClientPortalViews.roots(level.dimension().location()).isEmpty()) {
            return true;
        }
        visibleCandidates.clear();
        return false;
    }

    public void draw(Matrix4fc view, Matrix4fc projection, int localDepth, int width, int height,
                     float scale, int jitterFrame, float time) {
        var game = Minecraft.getInstance();
        visibleCandidates.clear();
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
        List<View> apertures = new ArrayList<>(roots.size());
        float jitterX = jitterX(jitterFrame, width);
        float jitterY = jitterY(jitterFrame, height);
        for (int i = 0; i < roots.size(); i++) {
            var root = roots.get(i);
            Aperture aperture = Aperture.of(root, eye, i + 1);
            if (aperture.intersects(frustum)) {
                var bounds = aperture.bounds(viewProjection, width, height, scale, jitterX, jitterY);
                if (bounds.width() > 0 && bounds.height() > 0) {
                    apertures.add(new View(root, aperture, bounds, 0));
                }
            }
        }
        if (apertures.isEmpty()) {
            return;
        }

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
            glActiveTexture(GL_TEXTURE0);
            int previousTexture = glGetInteger(GL_TEXTURE_BINDING_2D);
            int previousSampler = glGetInteger(GL_SAMPLER_BINDING);
            try {
                prepare(width, height);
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
                glBindTexture(GL_TEXTURE_2D, localDepth);
                glUseProgram(program);
                glUniform1i(uniforms.localDepth(), 0);
                glUniformMatrix4fv(uniforms.viewProjection(), false, viewProjection.get(stack.mallocFloat(16)));
                glUniform1f(uniforms.scale(), scale);
                glUniform1f(uniforms.time(), time);
                glUniform2f(uniforms.jitter(), jitterX, jitterY);
                for (int i = 0; i < apertures.size(); i++) {
                    if (queries.size() == i) {
                        queries.add(glGenQueries());
                    }
                    int query = queries.get(i);
                    View candidate = apertures.get(i);
                    glBeginQuery(GL_ANY_SAMPLES_PASSED, query);
                    candidate.aperture().draw(uniforms);
                    glEndQuery(GL_ANY_SAMPLES_PASSED);
                    visibleCandidates.add(new View(candidate.root(), candidate.aperture(), candidate.bounds(), query));
                }
                if (READBACK_PROBE && probeFrames++ % 60 == 0) {
                    inspectMask(width, height);
                }
            } finally {
                glBindTexture(GL_TEXTURE_2D, previousTexture);
                glBindSampler(0, previousSampler);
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
        }
    }

    public int texture() {
        return visibleCandidates.isEmpty() ? 0 : owners;
    }

    int entryDepth() {
        return entryDepth;
    }

    List<View> views() {
        return visibleCandidates;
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

    private void prepare(int width, int height) {
        if (program == 0) {
            program = link("aperture.vert", "aperture.frag");
            uniforms = new Uniforms(location("localDepth"), location("viewProjection"), location("center"),
                location("tangent"), location("halfSize"), location("amplitude"), location("renderScale"),
                location("jitter"), location("time"), location("seed"), location("viewId"));
            vao = glGenVertexArrays();
            framebuffer = glGenFramebuffers();
            owners = glGenTextures();
            entryDepth = glGenTextures();
        }
        if (this.width == width && this.height == height) {
            return;
        }
        glBindTexture(GL_TEXTURE_2D, owners);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_R32UI, width, height, 0, GL_RED_INTEGER, GL_UNSIGNED_INT, 0L);
        glBindTexture(GL_TEXTURE_2D, entryDepth);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT32F, width, height, 0, GL_DEPTH_COMPONENT, GL_FLOAT, 0L);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
        glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, owners, 0);
        glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, entryDepth, 0);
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
            glDeleteTextures(entryDepth);
            glDeleteTextures(owners);
            glDeleteFramebuffers(framebuffer);
            glDeleteVertexArrays(vao);
            glDeleteProgram(program);
            program = 0;
        }
        width = 0;
        height = 0;
        visibleCandidates.clear();
        queries.forEach(query -> glDeleteQueries(query));
        queries.clear();
    }

    static int link(String vertexName, String fragmentName) {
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

    record Bounds(int x, int y, int width, int height) {}

    record View(PortalViews.Root root, Aperture aperture, Bounds bounds, int query) {
        int id() {
            return aperture.id();
        }
    }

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

        Bounds bounds(Matrix4fc transform, int width, int height, float scale, float jitterX, float jitterY) {
            float minX = width;
            float minY = height;
            float maxX = 0;
            float maxY = 0;
            var point = new Vector4f();
            for (int i = 0; i < 4; i++) {
                float u = ((i & 1) * 2 - 1) * (halfWidth + amplitude);
                float v = ((i >> 1) * 2 - 1) * (halfHeight + amplitude);
                transform.transform(point.set(x + (alongX ? u : 0), y + v, z + (alongX ? 0 : u), 1));
                if (point.w <= 0.001F) {
                    return new Bounds(0, 0, width, height);
                }
                float pixelX = (point.x / point.w * scale + scale + jitterX) * (0.5F * width);
                float pixelY = (point.y / point.w * scale + scale + jitterY) * (0.5F * height);
                minX = Math.min(minX, pixelX);
                minY = Math.min(minY, pixelY);
                maxX = Math.max(maxX, pixelX);
                maxY = Math.max(maxY, pixelY);
            }
            int left = Math.max(0, (int) Math.floor(minX) - 1);
            int bottom = Math.max(0, (int) Math.floor(minY) - 1);
            int right = Math.min(width, (int) Math.ceil(maxX) + 1);
            int top = Math.min(height, (int) Math.ceil(maxY) + 1);
            return new Bounds(left, bottom, right - left, top - bottom);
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
