package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalOutline;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.concurrent.CompletableFuture;

import static org.lwjgl.opengl.GL45C.*;

/** A missing or loading mask admits no portal pixels. Only the render thread owns texture names. */
@Mod.EventBusSubscriber(modid = OpticsPortals.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class PortalMaskTextures implements AutoCloseable {
    private static volatile long generation;
    private long loadedGeneration;
    private final LinkedHashMap<PortalOutline.Mask, Entry> entries = new LinkedHashMap<>(16, 0.75F, true);
    private record Pixels(int width, int height, byte[] data) {}
    private static final class Entry {
        CompletableFuture<Pixels> pixels;
        int texture;
        Entry(CompletableFuture<Pixels> pixels) { this.pixels = pixels; }
    }

    @SubscribeEvent
    public static void register(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) resources -> generation++);
    }

    int texture(PortalOutline.Mask mask) {
        if (loadedGeneration != generation) {
            close();
            loadedGeneration = generation;
        }
        var entry = entries.computeIfAbsent(mask, key -> {
            var resources = Minecraft.getInstance().getResourceManager();
            return new Entry(CompletableFuture.supplyAsync(() -> decode(key, resources), Util.backgroundExecutor()));
        });
        if (entry.pixels != null && entry.pixels.isDone()) {
            var pixels = entry.pixels.join();
            entry.pixels = null;
            if (pixels != null) entry.texture = upload(pixels);
        }
        if (entries.size() > 64) release(entries.pollFirstEntry().getValue());
        return entry.texture;
    }

    private static Pixels decode(PortalOutline.Mask mask, ResourceManager resources) {
        if (mask instanceof PortalOutline.Bits bits) {
            byte[] data = new byte[bits.width() * bits.height()];
            for (int y = 0; y < bits.height(); y++) {
                for (int x = 0; x < bits.width(); x++) data[y * bits.width() + x] = (byte) (bits.contains(x, y) ? 255 : 0);
            }
            return new Pixels(bits.width(), bits.height(), data);
        }
        var id = ((PortalOutline.Texture) mask).id();
        var file = new ResourceLocation(id.getNamespace(), "textures/portal_masks/" + id.getPath() + ".png");
        try (var stream = resources.open(file); var image = NativeImage.read(stream)) {
            int w = image.getWidth(), h = image.getHeight();
            if (w > 4096 || h > 4096) throw new IOException("Mask exceeds 4096 pixels on one axis");
            byte[] data = new byte[w * h];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) data[y * w + x] = (byte) (image.getPixelRGBA(x, y) >>> 24);
            }
            return new Pixels(w, h, data);
        } catch (IOException | RuntimeException failure) {
            LogUtils.getLogger().warn("Cannot read portal mask {}: {}", file, failure.toString());
            return null;
        }
    }

    private static int upload(Pixels pixels) {
        int texture = glCreateTextures(GL_TEXTURE_2D);
        glTextureStorage2D(texture, 1, GL_R8, pixels.width(), pixels.height());
        glTextureParameteri(texture, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTextureParameteri(texture, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        int buffer = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
        int row = glGetInteger(GL_UNPACK_ROW_LENGTH), align = glGetInteger(GL_UNPACK_ALIGNMENT);
        int x = glGetInteger(GL_UNPACK_SKIP_PIXELS), y = glGetInteger(GL_UNPACK_SKIP_ROWS);
        var bytes = MemoryUtil.memAlloc(pixels.data().length);
        try {
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
            glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
            glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
            glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
            glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
            glTextureSubImage2D(texture, 0, 0, 0, pixels.width(), pixels.height(), GL_RED, GL_UNSIGNED_BYTE, bytes.put(pixels.data()).flip());
        } finally {
            MemoryUtil.memFree(bytes);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, buffer);
            glPixelStorei(GL_UNPACK_ALIGNMENT, align);
            glPixelStorei(GL_UNPACK_ROW_LENGTH, row);
            glPixelStorei(GL_UNPACK_SKIP_ROWS, y);
            glPixelStorei(GL_UNPACK_SKIP_PIXELS, x);
        }
        return texture;
    }

    private static void release(Entry e) {
        if (e.pixels != null) e.pixels.cancel(false);
        if (e.texture != 0) glDeleteTextures(e.texture);
    }

    @Override
    public void close() {
        entries.values().forEach(PortalMaskTextures::release);
        entries.clear();
    }
}
