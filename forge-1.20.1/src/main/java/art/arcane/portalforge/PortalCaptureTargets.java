package art.arcane.portalforge;

import org.lwjgl.system.MemoryStack;

import static org.lwjgl.opengl.GL45C.*;

/** Scratch G-buffer for one cropped opaque destination draw. Resolve before the next path reuses it. */
final class PortalCaptureTargets implements AutoCloseable {
    private static final int FIRST_UNIT = 5;
    private static final int[] FORMATS = {GL_RGBA16, GL_RGBA8, GL_RGBA16, GL_DEPTH_COMPONENT32F};
    private final int[] textures = new int[FORMATS.length];
    private int framebuffer, lodFramebuffer, lodDepth, lodDistance;
    private ResolveProgram nearResolve, lodResolve;
    private record ResolveProgram(int id, int view, int region, int stamp, int depthClip) {}

    void warmup() {
        if (nearResolve == null) nearResolve = resolveProgram("capture_resolve.frag");
        if (lodResolve == null) lodResolve = resolveProgram("capture_lod_resolve.frag");
    }

    boolean prepare(PortalCrop requested) {
        if (requested.width() <= capacityWidth && requested.height() <= capacityHeight) return true;
        return PortalFrameBudget.FRAME.run(PortalFrameBudget.Work.CROP,
            () -> allocate(requested.width(), requested.height()));
    }
    private int capacityWidth, capacityHeight;
    private int width, height, idleFrames;

    void beginFrame() {
        long bytes = (long) capacityWidth * capacityHeight * (lodFramebuffer == 0 ? 24 : 44);
        PortalLoadTrace.add(PortalLoadTrace.Field.residentBytes, bytes);
        if (framebuffer != 0 && ++idleFrames >= PortalFrameCache.idleLimit(bytes)) releaseStorage();
    }

    private PortalCrop crop;
    PortalCrop crop() { return crop; }

    void begin(PortalCrop crop, int viewportWidth, int viewportHeight, MemoryStack stack) {
        this.crop = crop;
        idleFrames = 0;
        width = crop.width();
        height = crop.height();
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
        crop.viewport(viewportWidth, viewportHeight);
        glClearBufferfv(GL_DEPTH, 0, stack.floats(1));
    }

    void resolve(BlissPortalMask.View view, int vao, int viewportWidth, int viewportHeight, boolean depthClip,
                 MemoryStack stack) {
        glViewport(0, 0, viewportWidth, viewportHeight);
        var b = view.bounds();
        glScissor(b.x(), b.y(), b.width(), b.height());
        sample(view, vao, nearResolve, textures[3], 0, depthClip, stack);
    }

    int nearDepth() { return textures[3]; }
    int width() { return width; }
    int height() { return height; }

    boolean prepareLod() {
        if (lodFramebuffer != 0) return true;
        PortalFrameBudget.FRAME.run(PortalFrameBudget.Work.CROP, this::lodFramebuffer);
        return false;
    }

    int lodFramebuffer() {
        if (lodFramebuffer != 0) return lodFramebuffer;
        lodFramebuffer = glCreateFramebuffers();
        lodDepth = texture(GL_DEPTH_COMPONENT32F);
        lodDistance = texture(GL_RGBA32F);
        for (int i = 0; i < 3; i++)
            glNamedFramebufferTexture(lodFramebuffer, GL_COLOR_ATTACHMENT0 + i, textures[i], 0);
        glNamedFramebufferTexture(lodFramebuffer, GL_COLOR_ATTACHMENT4, lodDistance, 0);
        glNamedFramebufferTexture(lodFramebuffer, GL_DEPTH_ATTACHMENT, lodDepth, 0);
        glNamedFramebufferDrawBuffers(lodFramebuffer, new int[]{GL_COLOR_ATTACHMENT0, GL_COLOR_ATTACHMENT1, GL_COLOR_ATTACHMENT2, GL_NONE, GL_COLOR_ATTACHMENT4});
        check(lodFramebuffer);
        return lodFramebuffer;
    }

    /** Voxy calls this with its full-size destination FBO available, under its state guard. */
    void resolveLod(int destination, BlissPortalMask.View view, int vao, int fullWidth, int fullHeight, int owners, int stamp, int entryDepth) {
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, destination);
        glViewport(0, 0, fullWidth, fullHeight);
        var b = view.bounds();
        glEnable(GL_SCISSOR_TEST);
        glScissor(b.x(), b.y(), b.width(), b.height());
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_STENCIL_TEST);
        glDisable(GL_CULL_FACE);
        glDepthMask(false);
        for (int i = 0; i <= 4; i++) glDisablei(GL_BLEND, i);
        glBindTextureUnit(1, owners);
        glBindSampler(1, 0);
        try (var stack = MemoryStack.stackPush()) {
            glBindTextureUnit(4, entryDepth);
            glBindSampler(4, 0);
            sample(view, vao, lodResolve, lodDistance, stamp, entryDepth != 0, stack);
        }
    }

    private static ResolveProgram resolveProgram(String fragment) {
        int id = BlissPortalMask.link("terrain_depth.vert", fragment);
        glUseProgram(id);
        glUniform1i(glGetUniformLocation(id, "owners"), 1);
        glUniform1i(glGetUniformLocation(id, "entryDepth"), 4);
        for (int i = 0; i < 4; i++) glUniform1i(glGetUniformLocation(id, "capture" + i), FIRST_UNIT + i);
        return new ResolveProgram(id, glGetUniformLocation(id, "viewId"), glGetUniformLocation(id, "captureRegion"), glGetUniformLocation(id, "stamp"), glGetUniformLocation(id, "depthClip"));
    }

    private void sample(BlissPortalMask.View view, int vao, ResolveProgram program, int fourth, int stamp, boolean depthClip, MemoryStack stack) {
        var b = crop.bounds();
        glUseProgram(program.id());
        glUniform1ui(program.view(), view.id());
        glUniform1i(program.depthClip(), depthClip ? 1 : 0);
        if (program.stamp() >= 0) glUniform1f(program.stamp(), stamp);
        glUniform4f(program.region(), b.x(), b.y(), (float) width / b.width(), (float) height / b.height());
        int active = glGetInteger(GL_ACTIVE_TEXTURE);
        var bindings = stack.mallocInt(textures.length);
        var samplers = stack.mallocInt(textures.length);
        for (int i = 0; i < textures.length; i++) {
            int unit = FIRST_UNIT + i;
            glActiveTexture(GL_TEXTURE0 + unit);
            bindings.put(i, glGetInteger(GL_TEXTURE_BINDING_2D));
            samplers.put(i, glGetInteger(GL_SAMPLER_BINDING));
            glBindTexture(GL_TEXTURE_2D, i == 3 ? fourth : textures[i]);
            glBindSampler(unit, 0);
        }
        glBindVertexArray(vao);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        for (int i = 0; i < textures.length; i++) {
            int unit = FIRST_UNIT + i;
            glActiveTexture(GL_TEXTURE0 + unit);
            glBindTexture(GL_TEXTURE_2D, bindings.get(i));
            glBindSampler(unit, samplers.get(i));
        }
        glActiveTexture(active);
    }

    private void allocate(int requiredWidth, int requiredHeight) {
        int nextWidth = Math.max(capacityWidth, (requiredWidth + 31) & ~31);
        int nextHeight = Math.max(capacityHeight, (requiredHeight + 31) & ~31);
        releaseStorage();
        capacityWidth = nextWidth;
        capacityHeight = nextHeight;
        framebuffer = glCreateFramebuffers();
        for (int i = 0; i < FORMATS.length; i++) {
            int texture = textures[i] = texture(FORMATS[i]);
            glNamedFramebufferTexture(framebuffer, i == 3 ? GL_DEPTH_ATTACHMENT : GL_COLOR_ATTACHMENT0 + i, texture, 0);
        }
        glNamedFramebufferDrawBuffers(framebuffer, new int[]{GL_COLOR_ATTACHMENT0, GL_COLOR_ATTACHMENT1, GL_COLOR_ATTACHMENT2});
        check(framebuffer);
    }

    private int texture(int format) {
        int texture = glCreateTextures(GL_TEXTURE_2D);
        glTextureStorage2D(texture, 1, format, capacityWidth, capacityHeight);
        glTextureParameteri(texture, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTextureParameteri(texture, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        return texture;
    }

    private static void check(int framebuffer) {
        int status = glCheckNamedFramebufferStatus(framebuffer, GL_DRAW_FRAMEBUFFER);
        if (status != GL_FRAMEBUFFER_COMPLETE) throw new IllegalStateException("Portal capture framebuffer status " + status);
    }

    private void releaseStorage() {
        if (framebuffer != 0 && Boolean.getBoolean("optics.portal.captureProbe")) com.mojang.logging.LogUtils.getLogger()
            .info("Optics released cropped G-buffer {}x{} lod={}", capacityWidth, capacityHeight, lodFramebuffer != 0);
        glDeleteFramebuffers(framebuffer);
        glDeleteTextures(textures);
        glDeleteFramebuffers(lodFramebuffer);
        glDeleteTextures(lodDepth);
        glDeleteTextures(lodDistance);
        java.util.Arrays.fill(textures, 0);
        framebuffer = capacityWidth = capacityHeight = lodFramebuffer = lodDepth = lodDistance = 0;
    }

    @Override
    public void close() {
        releaseStorage();
        if (nearResolve != null) glDeleteProgram(nearResolve.id());
        if (lodResolve != null) glDeleteProgram(lodResolve.id());
        nearResolve = lodResolve = null;
    }
}
