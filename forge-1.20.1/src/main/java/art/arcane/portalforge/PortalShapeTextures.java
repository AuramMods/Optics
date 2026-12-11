package art.arcane.portalforge;

import art.arcane.optics.shape.ShapeDescriptor;
import net.minecraft.Util;
import net.minecraft.core.Direction;

import java.util.LinkedHashMap;
import java.util.concurrent.CompletableFuture;

import static org.lwjgl.opengl.GL45C.*;

/** Keeps fitted, padded signed distances resident across cameras and links of the same shape. */
final class PortalShapeTextures implements AutoCloseable {
    private static final int MAX_TEXTURES = 24;
    private static final int TEXELS_PER_BLOCK = 16;
    private static final int MAX_EDGE = 256;

    private final LinkedHashMap<Key, Integer> textures = new LinkedHashMap<>(16, 0.75F, true);
    private Pending pending;

    int texture(PortalViews.Root root, ShapeDescriptor descriptor, float amplitude) {
        var opening = root.source().opening();
        float padding = Math.max(0.5f, (float)Math.ceil(amplitude * 2) * 0.5f);
        var key = new Key(opening.width(), opening.height(), opening.facing(), descriptor, padding);
        if (pending != null && pending.pixels().isDone()) {
            var finished = pending;
            pending = null;
            textures.put(finished.key(), upload(finished.pixels().join()));
        }
        var resident = textures.get(key);
        if (textures.size() > MAX_TEXTURES) glDeleteTextures(textures.pollFirstEntry().getValue());
        if (resident != null) return resident;
        if (pending == null) {
            pending = new Pending(key, CompletableFuture.supplyAsync(() -> sample(root, key), Util.backgroundExecutor()));
        }
        return 0;
    }

    private static Pixels sample(PortalViews.Root root, Key key) {
        var source = root.source();
        var plane = source.opening().definition(source.id(), root.target().id(), key.shape()).planeShape();
        float padding = key.padding();
        float paddedWidth = key.columns() + padding * 2;
        float paddedHeight = key.rows() + padding * 2;
        int width = Math.min(MAX_EDGE, (int) (paddedWidth * TEXELS_PER_BLOCK));
        int height = Math.min(MAX_EDGE, (int) (paddedHeight * TEXELS_PER_BLOCK));
        float[] samples = new float[width * height];
        for (int y = 0; y < height; y++) {
            double row = (y + 0.5) * paddedHeight / height - padding;
            for (int x = 0; x < width; x++) {
                double column = (x + 0.5) * paddedWidth / width - padding;
                samples[y * width + x] = (float) plane.signedDistance(column, row);
            }
        }
        return new Pixels(width, height, samples);
    }

    private static int upload(Pixels pixels) {
        int texture = glCreateTextures(GL_TEXTURE_2D);
        glTextureStorage2D(texture, 1, GL_R16F, pixels.width(), pixels.height());
        glTextureParameteri(texture, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTextureParameteri(texture, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTextureParameteri(texture, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTextureParameteri(texture, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        int unpackBuffer = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
        int rowLength = glGetInteger(GL_UNPACK_ROW_LENGTH);
        int skipRows = glGetInteger(GL_UNPACK_SKIP_ROWS);
        int skipPixels = glGetInteger(GL_UNPACK_SKIP_PIXELS);
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
        glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
        try {
            glTextureSubImage2D(texture, 0, 0, 0, pixels.width(), pixels.height(), GL_RED, GL_FLOAT, pixels.samples());
        } finally {
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, unpackBuffer);
            glPixelStorei(GL_UNPACK_ROW_LENGTH, rowLength);
            glPixelStorei(GL_UNPACK_SKIP_ROWS, skipRows);
            glPixelStorei(GL_UNPACK_SKIP_PIXELS, skipPixels);
        }
        return texture;
    }

    @Override
    public void close() {
        if (pending != null) {
            pending.pixels().cancel(false);
            pending = null;
        }
        textures.values().forEach(texture -> glDeleteTextures(texture));
        textures.clear();
    }

    private record Key(int columns, int rows, Direction facing, ShapeDescriptor shape, float padding) {}
    private record Pending(Key key, CompletableFuture<Pixels> pixels) {}
    private record Pixels(int width, int height, float[] samples) {}
}
