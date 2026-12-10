package art.arcane.portalforge;

import art.arcane.optics.stream.ViewStreamLimits;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LightChunk;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraftforge.client.model.data.ModelData;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Objects;

/** Immutable inputs for the asynchronous build of a single section and its one-block halo. */
final class PortalTerrainMesh implements BlockAndTintGetter {
    static final int STRIDE = 32;
    private static final float[] FULL_BRIGHTNESS = {1, 1, 1, 1};
    private static final LevelLightEngine EMPTY_LIGHT = new LevelLightEngine(new LightChunkGetter() {
        @Override
        public LightChunk getChunkForLighting(int x, int z) {
            return null;
        }

        @Override
        public BlockGetter getLevel() {
            return EmptyBlockGetter.INSTANCE;
        }
    }, false, false);

    private final SectionPos center;
    private final PortalSection[] inputs;
    private final Biome fallbackBiome;
    private final ClientPortalViews.MeshEnvironment environment;

    PortalTerrainMesh(PortalSection.Key key, Biome biome, ClientPortalViews.MeshEnvironment environment) {
        this.center = SectionPos.of(key.section());
        this.fallbackBiome = biome;
        this.environment = environment;
        this.inputs = new PortalSection[27];
        for (int y = -1; y <= 1; y++) {
            for (int z = -1; z <= 1; z++) {
                for (int x = -1; x <= 1; x++) {
                    long neighbor = SectionPos.asLong(center.x() + x, center.y() + y, center.z() + z);
                    inputs[index(x, y, z)] = ClientPortalViews.section(new PortalSection.Key(key.dimension(), neighbor));
                }
            }
        }
    }

    boolean current(PortalSection.Key key) {
        if (!Objects.equals(environment, ClientPortalViews.meshEnvironment(key))) {
            return false;
        }
        for (int y = -1; y <= 1; y++) {
            for (int z = -1; z <= 1; z++) {
                for (int x = -1; x <= 1; x++) {
                    long neighbor = SectionPos.asLong(center.x() + x, center.y() + y, center.z() + z);
                    if (inputs[index(x, y, z)] != ClientPortalViews.section(new PortalSection.Key(key.dimension(), neighbor))) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    boolean empty() {
        return inputs[index(0, 0, 0)].brick().isEmpty();
    }

    ByteBuffer build(BlockRenderDispatcher renderer) {
        var vertices = new Vertices();
        var pose = new PoseStack();
        var position = new BlockPos.MutableBlockPos();
        var random = RandomSource.create(0);
        ModelBlockRenderer.enableCaching();
        try {
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        position.set(center.minBlockX() + x, center.minBlockY() + y, center.minBlockZ() + z);
                        BlockState state = getBlockState(position);
                        if (state.getRenderShape() != RenderShape.MODEL) {
                            continue;
                        }
                        var model = renderer.getBlockModel(state);
                        ModelData data = model.getModelData(this, position, state, ModelData.EMPTY);
                        random.setSeed(state.getSeed(position));
                        pose.pushPose();
                        pose.translate(x, y, z);
                        for (RenderType layer : model.getRenderTypes(state, random, data)) {
                            if (layer == RenderType.solid() || layer == RenderType.cutout() || layer == RenderType.cutoutMipped()) {
                                renderer.renderBatched(state, position, this, pose, vertices, true, random, data, layer);
                            }
                        }
                        pose.popPose();
                    }
                }
            }
            return vertices.buffer.flip();
        } finally {
            ModelBlockRenderer.clearCache();
        }
    }

    private static int index(int x, int y, int z) {
        return ((y + 1) * 3 + z + 1) * 3 + x + 1;
    }

    private PortalSection section(BlockPos position) {
        int x = SectionPos.blockToSectionCoord(position.getX()) - center.x();
        int y = SectionPos.blockToSectionCoord(position.getY()) - center.y();
        int z = SectionPos.blockToSectionCoord(position.getZ()) - center.z();
        return Math.abs(x) <= 1 && Math.abs(y) <= 1 && Math.abs(z) <= 1 ? inputs[index(x, y, z)] : null;
    }

    private static int cell(BlockPos position) {
        return ViewStreamLimits.brickCellIndex(position.getX() & 15, position.getY() & 15, position.getZ() & 15);
    }

    @Override
    public BlockState getBlockState(BlockPos position) {
        var section = section(position);
        return Block.stateById(section == null ? 0 : section.brick().paletteIdAt(cell(position)));
    }

    @Override
    public FluidState getFluidState(BlockPos position) {
        return getBlockState(position).getFluidState();
    }

    @Override
    public BlockEntity getBlockEntity(BlockPos position) {
        return null;
    }

    @Override
    public float getShade(Direction direction, boolean shade) {
        return 1.0F;
    }

    @Override
    public float getShade(float x, float y, float z, boolean shade) {
        return 1.0F;
    }

    @Override
    public int getBlockTint(BlockPos position, ColorResolver resolver) {
        return resolver.getColor(fallbackBiome, position.getX(), position.getZ());
    }

    @Override
    public LevelLightEngine getLightEngine() {
        return EMPTY_LIGHT;
    }

    @Override
    public int getBrightness(LightLayer layer, BlockPos position) {
        var section = section(position);
        if (section == null || !section.brick().hasLight()) {
            return 0;
        }
        var nibbles = layer == LightLayer.SKY ? section.brick().skyLight() : section.brick().blockLight();
        int cell = cell(position);
        return (nibbles[cell >>> 1] >>> ((cell & 1) << 2)) & 15;
    }

    @Override
    public int getRawBrightness(BlockPos position, int skyDarken) {
        return Math.max(getBrightness(LightLayer.BLOCK, position), getBrightness(LightLayer.SKY, position) - skyDarken);
    }

    @Override
    public int getHeight() {
        return environment == null ? 48 : environment.height();
    }

    @Override
    public int getMinBuildHeight() {
        return environment == null ? center.minBlockY() - 16 : environment.minY();
    }

    // Keep this layout independent of Oculus' extended BufferBuilder formats.
    private static final class Vertices implements VertexConsumer {
        private ByteBuffer buffer = ByteBuffer.allocate(4096).order(ByteOrder.nativeOrder());
        private float[] ambient;
        private int corner;

        @Override
        public void putBulkData(PoseStack.Pose pose, BakedQuad quad, float[] shade, float red, float green, float blue,
                                float alpha, int[] light, int overlay, boolean readColors) {
            ambient = shade;
            corner = 0;
            try {
                VertexConsumer.super.putBulkData(pose, quad, FULL_BRIGHTNESS, red, green, blue, alpha, light, overlay, readColors);
            } finally {
                ambient = null;
            }
        }

        @Override
        public VertexConsumer vertex(double x, double y, double z) {
            if (buffer.remaining() < STRIDE) {
                buffer = ByteBuffer.allocate(buffer.capacity() * 2).order(buffer.order()).put(buffer.flip());
            }
            buffer.putFloat((float) x).putFloat((float) y).putFloat((float) z);
            return this;
        }

        @Override
        public VertexConsumer color(int red, int green, int blue, int alpha) {
            int ao = ambient == null ? alpha : Math.round(alpha * ambient[corner++ & 3]);
            buffer.put((byte) red).put((byte) green).put((byte) blue).put((byte) ao);
            return this;
        }

        @Override
        public VertexConsumer uv(float u, float v) {
            buffer.putFloat(u).putFloat(v);
            return this;
        }

        @Override
        public VertexConsumer overlayCoords(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer uv2(int block, int sky) {
            buffer.putShort((short) block).putShort((short) sky);
            return this;
        }

        @Override
        public VertexConsumer normal(float x, float y, float z) {
            buffer.put((byte) Math.round(x * 127)).put((byte) Math.round(y * 127)).put((byte) Math.round(z * 127));
            return this;
        }

        @Override
        public void endVertex() {
            buffer.put((byte) 0);
        }

        @Override
        public void defaultColor(int red, int green, int blue, int alpha) {}

        @Override
        public void unsetDefaultColor() {}
    }
}
