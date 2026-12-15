package art.arcane.portalforge;

import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.portalforge.mixin.BlissShaderPackDimensions;
import com.mojang.logging.LogUtils;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.shaderpack.include.AbsolutePackPath;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.lwjgl.opengl.GL45C.*;

/** Owns the resident Bliss material and propagated light for streamed destination sections. */
final class PortalLightVolume implements AutoCloseable {
    private static final int SIDE = 48;
    private static final int REGIONS = 8;
    private static final int PALETTE_SIZE = 2048;
    private static final int SOLID = 1; // BLOCK_LPV_SOLID in Bliss's block palette.
    private static final int PROPAGATION_STEPS = 24;
    private static final int FIRST_VISIBLE_STEPS = 8;
    private static final int IDLE_FRAMES = 120;

    private final Region[] regions = new Region[REGIONS];
    private int palette;
    private int materials;
    private int light;
    private int nextLight;
    private int transport;
    private int paletteProgram;
    private int layerUniform;
    private int scan;
    private final short[] converted = new short[ViewStreamLimits.BRICK_CELLS];
    private boolean unavailable;

    void resetRegions() {
        Arrays.fill(regions, null);
    }

    void dropped(PortalSection.Key key) {
        for (var region : regions) {
            if (region == null || !region.dimension.equals(key.dimension())) continue;
            if (region.keys[13].equals(key)) regions[region.slot] = null;
            else if (Arrays.asList(region.keys).contains(key)) {
                region.ready = false;
                region.remaining = PROPAGATION_STEPS;
            }
        }
    }

    Region request(BlissPortalMask.View view, int frame) {
        if (unavailable) return null;
        var opening = view.root().target().opening();
        var center = SectionPos.of(view.root().destinationBlock(ClientPortalViews.animationTime()));
        var origin = SectionPos.of(center.x() - 1, center.y() - 1, center.z() - 1);
        int available = -1;
        for (int slot = 0; slot < regions.length; slot++) {
            var region = regions[slot];
            if (region != null && region.dimension.equals(opening.dimension()) && region.origin.equals(origin)) {
                region.lastVisible = frame;
                return region;
            }
            if (region == null || frame - region.lastVisible > IDLE_FRAMES) available = slot;
        }
        if (available == -1) return null;
        var region = new Region(opening.dimension(), origin, available, frame);
        regions[available] = region;
        return region;
    }

    void update(int frame) {
        if (unavailable) return;
        if (light != 0) PortalLoadTrace.add(PortalLoadTrace.Field.residentBytes,
            10L * SIDE * SIDE * SIDE * REGIONS + 8L * PALETTE_SIZE);
        for (int offset = 0; offset < regions.length; offset++) {
            int slot = (scan + offset) % regions.length;
            var region = regions[slot];
            if (region == null || region.lastVisible != frame) continue;
            long generation = ClientPortalViews.sectionGeneration();
            if (region.remaining == 0 && region.generation == generation && region.uploads.next() < 0) continue;
            try {
                if (materials == 0) {
                    PortalFrameBudget.FRAME.run(PortalFrameBudget.Work.LIGHT, this::initialize);
                    return;
                }
                updateRegion(region, generation);
            } catch (RuntimeException failure) {
                LogUtils.getLogger().error("Could not propagate Bliss destination lighting", failure);
                unavailable = true;
                close();
            }
            scan = (slot + 1) % regions.length;
            return;
        }
    }

    int texture() {
        return light;
    }

    void warmup() {
        if (unavailable || transport != 0) return;
        try {
            unavailable = !compile();
        } catch (RuntimeException failure) {
            unavailable = true;
            close();
            LogUtils.getLogger().error("Could not prepare Bliss destination lighting", failure);
        }
    }

    private boolean compile() {
        var pack = Iris.getCurrentPack().orElseThrow();
        if (!pack.getShaderPackOptions().getOptionValues().getBooleanValueOrDefault("LPV_ENABLED")
                || GL.getCapabilities().glDispatchCompute == 0 || GL.getCapabilities().glCreateTextures == 0) return false;
        var sources = ((BlissShaderPackDimensions) (Object) pack).optics$sourceProvider();
        String paletteSource = sources.apply(AbsolutePackPath.fromAbsolutePath("/dimensions/compat/optics_lpv_palette.csh"));
        String transportSource = sources.apply(AbsolutePackPath.fromAbsolutePath("/dimensions/compat/optics_lpv_transport.csh"));
        if (paletteSource == null || transportSource == null) return false;

        transport = program(transportSource);
        glProgramUniform1i(transport, glGetUniformLocation(transport, "previous_light"), 0);
        glProgramUniform1i(transport, glGetUniformLocation(transport, "voxel_sampler"), 1);
        glProgramUniform1i(transport, glGetUniformLocation(transport, "light_data_sampler"), 2);
        layerUniform = glGetUniformLocation(transport, "opticsLayer");
        paletteProgram = program(paletteSource);
        return true;
    }

    private void initialize() {
        materials = volume(GL_R16UI, GL_NEAREST);
        light = volume(GL_RGBA8, GL_LINEAR);
        nextLight = volume(GL_RGBA8, GL_NEAREST);
        palette = glCreateTextures(GL_TEXTURE_2D);
        glTextureStorage2D(palette, 1, GL_RG32UI, PALETTE_SIZE, 1);
        glTextureParameteri(palette, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTextureParameteri(palette, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        var saved = new ComputeState();
        try {
            glUseProgram(paletteProgram);
            glBindImageTexture(0, palette, 0, false, 0, GL_WRITE_ONLY, GL_RG32UI);
            glDispatchCompute(PALETTE_SIZE / 64, 1, 1);
            glMemoryBarrier(GL_TEXTURE_FETCH_BARRIER_BIT);
        } finally {
            saved.restore();
            glDeleteProgram(paletteProgram);
            paletteProgram = 0;
        }
    }

    private static int volume(int format, int filter) {
        int texture = glCreateTextures(GL_TEXTURE_3D);
        glTextureStorage3D(texture, 1, format, SIDE, SIDE, SIDE * REGIONS);
        glTextureParameteri(texture, GL_TEXTURE_MIN_FILTER, filter);
        glTextureParameteri(texture, GL_TEXTURE_MAG_FILTER, filter);
        glTextureParameteri(texture, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTextureParameteri(texture, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glTextureParameteri(texture, GL_TEXTURE_WRAP_R, GL_CLAMP_TO_EDGE);
        return texture;
    }

    private void updateRegion(Region region, long generation) {
        int layer = region.slot * SIDE;
        if (!region.initialized) {
            if (!PortalFrameBudget.FRAME.take(PortalFrameBudget.Work.LIGHT, 0)) return;
            try (var stack = MemoryStack.stackPush()) {
                glClearTexSubImage(light, 0, 0, 0, layer, SIDE, SIDE, SIDE, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
                glClearTexSubImage(materials, 0, 0, 0, layer, SIDE, SIDE, SIDE, GL_RED_INTEGER, GL_UNSIGNED_SHORT,
                    stack.shorts((short) SOLID));
                region.initialized = true;
            } finally {
                PortalFrameBudget.FRAME.finish();
            }
        }
        if (region.observed != generation) {
            for (int index = 0; index < region.keys.length; index++) {
                var section = ClientPortalViews.section(region.keys[index]);
                region.uploads.set(index, section == null ? null : section.brick());
            }
            region.observed = generation;
        }
        if (region.uploads.next() >= 0) uploadChanges(region, layer);
        if (region.uploads.next() >= 0) return;
        region.generation = generation;
        if (region.remaining == 0 || !PortalFrameBudget.FRAME.take(PortalFrameBudget.Work.PROPAGATE, 0)) return;
        var saved = new ComputeState();
        try {
            glUseProgram(transport);
            glUniform1i(layerUniform, layer);
            glActiveTexture(GL_TEXTURE1);
            glBindTexture(GL_TEXTURE_3D, materials);
            glActiveTexture(GL_TEXTURE2);
            glBindTexture(GL_TEXTURE_2D, palette);
            glBindSampler(0, 0);
            glBindSampler(1, 0);
            glBindSampler(2, 0);
            glActiveTexture(GL_TEXTURE0);
            propagate(light, nextLight);
            propagate(nextLight, light);
            region.remaining -= 2;
            PortalLoadTrace.add(PortalLoadTrace.Field.steps, 2);
            region.ready |= region.remaining <= PROPAGATION_STEPS - FIRST_VISIBLE_STEPS;
            if (region.remaining == 0 && !region.converged) {
                region.converged = true;
                PortalFrameCache.refreshViews(root -> root.target().opening().dimension().equals(region.dimension)
                    && SectionPos.asLong(root.destinationBlock(ClientPortalViews.animationTime())) == region.keys[13].section());
            }
        } finally {
            saved.restore();
            PortalFrameBudget.FRAME.finish();
        }
    }

    private static void propagate(int input, int output) {
        glBindTexture(GL_TEXTURE_3D, input);
        glBindImageTexture(0, output, 0, true, 0, GL_WRITE_ONLY, GL_RGBA8);
        glDispatchCompute(SIDE / 8, SIDE / 8, SIDE / 4);
        glMemoryBarrier(GL_TEXTURE_FETCH_BARRIER_BIT | GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
    }

    private void uploadChanges(Region region, int layer) {
        int unpack = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
        int rowLength = glGetInteger(GL_UNPACK_ROW_LENGTH);
        int imageHeight = glGetInteger(GL_UNPACK_IMAGE_HEIGHT);
        int skipRows = glGetInteger(GL_UNPACK_SKIP_ROWS);
        int skipPixels = glGetInteger(GL_UNPACK_SKIP_PIXELS);
        int skipImages = glGetInteger(GL_UNPACK_SKIP_IMAGES);
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        glPixelStorei(GL_UNPACK_IMAGE_HEIGHT, 0);
        glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
        glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
        glPixelStorei(GL_UNPACK_SKIP_IMAGES, 0);
        try (var stack = MemoryStack.stackPush()) {
            var cells = stack.mallocShort(ViewStreamLimits.BRICK_CELLS);
            var materialIds = WorldRenderingSettings.INSTANCE.getBlockStateIds();
            java.util.function.IntUnaryOperator material = id -> {
                int mapped = id == 0 ? 0 : materialIds == null ? SOLID : materialIds.getOrDefault(Block.stateById(id), SOLID);
                return mapped >= 0 && mapped < PALETTE_SIZE ? mapped : SOLID;
            };
            for (int index = region.uploads.next(); index >= 0; index = region.uploads.next()) {
                if (!PortalFrameBudget.FRAME.take(PortalFrameBudget.Work.MATERIAL, cells.capacity() * Short.BYTES)) return;
                try {
                    var brick = region.uploads.brick(index);
                    int left = index % 3 * 16, bottom = index / 3 % 3 * 16, front = layer + index / 9 * 16;
                    if (brick == null || brick.bitsPerIndex() == 0) {
                        int uniform = brick == null ? SOLID : material.applyAsInt(brick.singlePaletteId());
                        glClearTexSubImage(materials, 0, left, bottom, front, 16, 16, 16, GL_RED_INTEGER,
                            GL_UNSIGNED_SHORT, stack.shorts((short) uniform));
                    } else {
                        PortalMaterialQueue.convert(brick, material, converted, cells.clear());
                        glTextureSubImage3D(materials, 0, left, bottom, front, 16, 16, 16, GL_RED_INTEGER, GL_UNSIGNED_SHORT, cells);
                    }
                    region.uploads.complete(index);
                    region.remaining = PROPAGATION_STEPS;
                    PortalLoadTrace.add(PortalLoadTrace.Field.materials, 1);
                } finally {
                    PortalFrameBudget.FRAME.finish();
                }
            }
        } finally {
            glPixelStorei(GL_UNPACK_ROW_LENGTH, rowLength);
            glPixelStorei(GL_UNPACK_IMAGE_HEIGHT, imageHeight);
            glPixelStorei(GL_UNPACK_SKIP_ROWS, skipRows);
            glPixelStorei(GL_UNPACK_SKIP_PIXELS, skipPixels);
            glPixelStorei(GL_UNPACK_SKIP_IMAGES, skipImages);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, unpack);
        }
    }

    private static int program(String source) {
        long start = PortalLoadTrace.start();
        int shader = glCreateShader(GL_COMPUTE_SHADER);
        int program = glCreateProgram();
        try {
            glShaderSource(shader, "#version 430 core\n" + source);
            glCompileShader(shader);
            if (glGetShaderi(shader, GL_COMPILE_STATUS) == GL_FALSE) {
                throw new IllegalStateException(glGetShaderInfoLog(shader));
            }
            glAttachShader(program, shader);
            PortalLoadTrace.add(PortalLoadTrace.Field.links, 1);
            glLinkProgram(program);
            if (glGetProgrami(program, GL_LINK_STATUS) == GL_FALSE) {
                throw new IllegalStateException(glGetProgramInfoLog(program));
            }
            return program;
        } catch (RuntimeException failure) {
            glDeleteProgram(program);
            throw failure;
        } finally {
            glDeleteShader(shader);
            PortalLoadTrace.elapsed(PortalLoadTrace.Field.linkNs, start);
        }
    }

    @Override
    public void close() {
        glDeleteProgram(transport);
        glDeleteProgram(paletteProgram);
        paletteProgram = 0;
        glDeleteTextures(palette);
        glDeleteTextures(materials);
        glDeleteTextures(light);
        glDeleteTextures(nextLight);
        transport = palette = materials = light = nextLight = 0;
        Arrays.fill(regions, null);
    }

    static final class Region {
        private final ResourceLocation dimension;
        private final SectionPos origin;
        private final int slot;
        private final PortalSection.Key[] keys = new PortalSection.Key[PortalMaterialQueue.SIZE];
        private final PortalMaterialQueue uploads = new PortalMaterialQueue();
        private long observed = -1;
        private long generation = -1;
        private int lastVisible;
        private int remaining;
        private boolean initialized;
        private boolean ready;
        private boolean converged;

        private Region(ResourceLocation dimension, SectionPos origin, int slot, int frame) {
            this.dimension = dimension;
            this.origin = origin;
            this.slot = slot;
            this.lastVisible = frame;
            for (int index = 0; index < keys.length; index++) {
                keys[index] = new PortalSection.Key(dimension, SectionPos.asLong(origin.x() + index % 3,
                    origin.y() + index / 3 % 3, origin.z() + index / 9));
            }
        }

        Sample sample(BlissPortalTerrain.Destination path) {
            if (!ready) return null;
            BlockPos base = origin.origin();
            var eye = path.eye();
            var offset = new Vector3f((float) (eye.x() - base.getX()), (float) (eye.y() - base.getY()),
                (float) (eye.z() - base.getZ()));
            return new Sample(slot * SIDE + 1, offset);
        }
    }

    record Sample(int firstSlice, Vector3f offset) {}

    private static final class ComputeState {
        private final int program = glGetInteger(GL_CURRENT_PROGRAM);
        private final int active = glGetInteger(GL_ACTIVE_TEXTURE);
        private final int image = glGetIntegeri(GL_IMAGE_BINDING_NAME, 0);
        private final int level = glGetIntegeri(GL_IMAGE_BINDING_LEVEL, 0);
        private final boolean layered = glGetIntegeri(GL_IMAGE_BINDING_LAYERED, 0) != 0;
        private final int layer = glGetIntegeri(GL_IMAGE_BINDING_LAYER, 0);
        private final int access = glGetIntegeri(GL_IMAGE_BINDING_ACCESS, 0);
        private final int format = glGetIntegeri(GL_IMAGE_BINDING_FORMAT, 0);
        private final int[] textures = new int[3];
        private final int[] samplers = new int[3];

        private ComputeState() {
            for (int unit = 0; unit < textures.length; unit++) {
                glActiveTexture(GL_TEXTURE0 + unit);
                textures[unit] = glGetInteger(unit == 2 ? GL_TEXTURE_BINDING_2D : GL_TEXTURE_BINDING_3D);
                samplers[unit] = glGetInteger(GL_SAMPLER_BINDING);
            }
        }

        private void restore() {
            for (int unit = 0; unit < textures.length; unit++) {
                glActiveTexture(GL_TEXTURE0 + unit);
                glBindTexture(unit == 2 ? GL_TEXTURE_2D : GL_TEXTURE_3D, textures[unit]);
                glBindSampler(unit, samplers[unit]);
            }
            glBindImageTexture(0, image, level, layered, layer, image == 0 ? GL_READ_ONLY : access,
                image == 0 ? GL_RGBA8 : format);
            glActiveTexture(active);
            glUseProgram(program);
        }
    }
}
