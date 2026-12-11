package art.arcane.portalforge;

import org.lwjgl.system.MemoryStack;

import static org.lwjgl.opengl.GL45C.*;

/** Scratch G-buffer for one cropped opaque destination draw. Resolve before the next path reuses it. */
final class PortalCaptureTargets implements AutoCloseable {
    private static final int FIRST_UNIT = 5;
    private static final int[] FORMATS = {GL_RGBA16, GL_RGBA8, GL_RGBA16, GL_DEPTH_COMPONENT32F};
    private final int[] textures = new int[FORMATS.length];
    private int framebuffer, program, viewUniform, sourceUniform;
    private int capacityWidth, capacityHeight;
    private int width, height;

    void begin(BlissPortalMask.Bounds region, double density, int viewportWidth, int viewportHeight, MemoryStack stack) {
        width = Math.max(1, (int) Math.ceil(region.width() * density));
        height = Math.max(1, (int) Math.ceil(region.height() * density));
        if (width > capacityWidth || height > capacityHeight) allocate(width, height);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
        float rx = (float) width / region.width();
        float ry = (float) height / region.height();
        // Move the original (jittered) projection into the crop. Depth and clipping remain in the same space.
        glViewportIndexedf(0, -region.x() * rx, -region.y() * ry, viewportWidth * rx, viewportHeight * ry);
        glScissor(0, 0, width, height);
        glClearBufferfv(GL_DEPTH, 0, stack.floats(1));
    }

    void resolve(BlissPortalMask.View view, int vao, int viewportWidth, int viewportHeight,
                 MemoryStack stack) {
        glViewport(0, 0, viewportWidth, viewportHeight);
        var b = view.bounds();
        glScissor(b.x(), b.y(), b.width(), b.height());
        if (program == 0) {
            program = BlissPortalMask.link("terrain_depth.vert", "capture_resolve.frag");
            glUseProgram(program);
            glUniform1i(glGetUniformLocation(program, "owners"), 1);
            for (int i = 0; i < textures.length; i++) glUniform1i(glGetUniformLocation(program, "capture" + i), FIRST_UNIT + i);
            viewUniform = glGetUniformLocation(program, "viewId");
            sourceUniform = glGetUniformLocation(program, "captureRegion");
        } else glUseProgram(program);
        glUniform1ui(viewUniform, view.id());
        glUniform4f(sourceUniform, b.x(), b.y(), (float) width / b.width(), (float) height / b.height());
        int active = glGetInteger(GL_ACTIVE_TEXTURE);
        var bindings = stack.mallocInt(textures.length);
        var samplers = stack.mallocInt(textures.length);
        for (int i = 0; i < textures.length; i++) {
            int unit = FIRST_UNIT + i;
            glActiveTexture(GL_TEXTURE0 + unit);
            bindings.put(i, glGetInteger(GL_TEXTURE_BINDING_2D));
            samplers.put(i, glGetInteger(GL_SAMPLER_BINDING));
            glBindTexture(GL_TEXTURE_2D, textures[i]);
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
        releaseStorage();
        capacityWidth = Math.max(capacityWidth, (requiredWidth + 31) & ~31);
        capacityHeight = Math.max(capacityHeight, (requiredHeight + 31) & ~31);
        framebuffer = glCreateFramebuffers();
        for (int i = 0; i < FORMATS.length; i++) {
            int texture = textures[i] = glCreateTextures(GL_TEXTURE_2D);
            glTextureStorage2D(texture, 1, FORMATS[i], capacityWidth, capacityHeight);
            glTextureParameteri(texture, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTextureParameteri(texture, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            glNamedFramebufferTexture(framebuffer, i == 3 ? GL_DEPTH_ATTACHMENT : GL_COLOR_ATTACHMENT0 + i, texture, 0);
        }
        glNamedFramebufferDrawBuffers(framebuffer, new int[]{GL_COLOR_ATTACHMENT0, GL_COLOR_ATTACHMENT1, GL_COLOR_ATTACHMENT2});
        int status = glCheckNamedFramebufferStatus(framebuffer, GL_DRAW_FRAMEBUFFER);
        if (status != GL_FRAMEBUFFER_COMPLETE) throw new IllegalStateException("Portal capture framebuffer status " + status);
    }

    private void releaseStorage() {
        glDeleteFramebuffers(framebuffer);
        glDeleteTextures(textures);
    }

    @Override
    public void close() {
        releaseStorage();
        java.util.Arrays.fill(textures, 0);
        glDeleteProgram(program);
        framebuffer = program = capacityWidth = capacityHeight = 0;
    }
}
