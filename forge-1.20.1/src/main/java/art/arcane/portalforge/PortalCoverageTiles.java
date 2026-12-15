package art.arcane.portalforge;

import org.joml.Matrix3f;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryStack;

import static org.lwjgl.opengl.GL45C.*;

/** Scratch classifications for one unambiguous root; all other masks use exact rasterization. */
final class PortalCoverageTiles implements AutoCloseable {
    static final int EDGE = 8;
    private int program, texture, capacityX, capacityY;
    private int inverseLocation, zLocation, marginLocation, originLocation, edgeLocation;

    void warmup() {
        if (program != 0) return;
        long start = PortalLoadTrace.start();
        try {
            int shader = BlissPortalMask.compile(GL_COMPUTE_SHADER, "aperture_tiles.comp");
            try {
                program = glCreateProgram();
                glAttachShader(program, shader);
                PortalLoadTrace.add(PortalLoadTrace.Field.links, 1);
                glLinkProgram(program);
                if (glGetProgrami(program, GL_LINK_STATUS) == GL_FALSE)
                    throw new IllegalStateException(glGetProgramInfoLog(program));
            } finally {
                glDeleteShader(shader);
            }
            inverseLocation = glGetUniformLocation(program, "pixelToUv");
            zLocation = glGetUniformLocation(program, "clipZ");
            marginLocation = glGetUniformLocation(program, "innerMargin");
            originLocation = glGetUniformLocation(program, "origin");
            edgeLocation = glGetUniformLocation(program, "edge");
        } finally {
            PortalLoadTrace.elapsed(PortalLoadTrace.Field.linkNs, start);
        }
    }

    int classify(BlissPortalMask.Bounds bounds, Matrix3f uvToPixel, Vector3f clipZ,
                 float marginX, float marginY, MemoryStack stack) {
        if (program == 0) return 0;
        int w = (bounds.width() + EDGE - 1) / EDGE;
        int h = (bounds.height() + EDGE - 1) / EDGE;
        if (w > capacityX || h > capacityY) {
            glDeleteTextures(texture);
            texture = glCreateTextures(GL_TEXTURE_2D);
            capacityX = Math.max(w, capacityX);
            capacityY = Math.max(h, capacityY);
            glTextureStorage2D(texture, 1, GL_R8UI, capacityX, capacityY);
            glTextureParameteri(texture, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTextureParameteri(texture, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        }
        int image = glGetIntegeri(GL_IMAGE_BINDING_NAME, 0);
        int level = glGetIntegeri(GL_IMAGE_BINDING_LEVEL, 0);
        int layer = glGetIntegeri(GL_IMAGE_BINDING_LAYER, 0);
        int layered = glGetIntegeri(GL_IMAGE_BINDING_LAYERED, 0);
        int access = glGetIntegeri(GL_IMAGE_BINDING_ACCESS, 0);
        int format = glGetIntegeri(GL_IMAGE_BINDING_FORMAT, 0);
        glUseProgram(program);
        glUniformMatrix3fv(inverseLocation, false, uvToPixel.invert(new Matrix3f()).get(stack.mallocFloat(9)));
        glUniform3f(zLocation, clipZ.x, clipZ.y, clipZ.z);
        glUniform2f(marginLocation, marginX, marginY);
        glUniform2i(originLocation, bounds.x(), bounds.y());
        glUniform1i(edgeLocation, EDGE);
        glBindImageTexture(0, texture, 0, false, 0, GL_WRITE_ONLY, GL_R8UI);
        glDispatchCompute(w, h, 1);
        glMemoryBarrier(GL_TEXTURE_FETCH_BARRIER_BIT | GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
        glBindImageTexture(0, image, level, layered != 0, layer, access, image == 0 ? GL_R8 : format);
        return texture;
    }

    @Override public void close() {
        glDeleteProgram(program);
        glDeleteTextures(texture);
        program = texture = capacityX = capacityY = 0;
    }
}
