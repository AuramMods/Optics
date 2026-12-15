package art.arcane.portalforge;

import art.arcane.optics.stream.ViewStreamLimits;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LightChunk;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraftforge.client.model.data.ModelData;

import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
    private final long linkage = ClientPortalViews.linkage();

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
        // An air section produces no geometry, including when a neighbor or the biome changes.
        if (empty()) return inputs[index(0, 0, 0)] == ClientPortalViews.section(key);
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

    boolean reusable(PortalTerrainMesh next) {
        if (linkage != next.linkage || fallbackBiome != next.fallbackBiome || !Objects.equals(environment, next.environment)
                || !center.equals(next.center)) return false;
        for (int slot = 0; slot < inputs.length; slot++) {
            var previous = inputs[slot];
            var current = next.inputs[slot];
            if (previous == current) continue;
            if (previous == null || current == null || !previous.key().equals(current.key()) || !previous.brick().equals(current.brick())) return false;
        }
        return true;
    }

    long retainedBytes() {
        long bytes = 512;
        for (var section : inputs) {
            if (section == null) continue;
            var brick = section.brick();
            bytes += 384L + brick.localPalette().length * 4L + brick.packedIndices().length * 8L;
            if (brick.hasLight()) bytes += 2 * ViewStreamLimits.LIGHT_NIBBLE_BYTES;
            for (var entity : brick.blockEntities()) bytes += 80L + entity.payload().length;
        }
        return bytes;
    }

    record Rotor(BlockState state, BlockPos position, int light) {}

    record IndexRange(int first, int end) {}

    record Built(ByteBuffer vertices, ByteBuffer translucents, List<Rotor> rotors,
                 Map<BlockPos, IndexRange> opaqueCameras, Map<BlockPos, IndexRange> translucentCameras) {}

    private static int indexCount(Vertices vertices) {
        return vertices.buffer.position() / (STRIDE * 4) * 6;
    }

    record BuiltActor(ByteBuffer vertices, float radius) {}

    record BuiltBogey(ByteBuffer vertices, float radius, boolean animated) {}

    // Compact the Bliss block IDs used by terrain.frag into the mesh's material byte. Zero belongs to entities.
    private static int opaqueMaterial(BlockState state) {
        var ids = WorldRenderingSettings.INSTANCE.getBlockStateIds();
        int id = ids == null ? -1 : ids.getOrDefault(state, -1);
        if (id >= 100 && id < 300) return 2;
        if (id >= 600 && id <= 604) return 3;
        if ((id >= 12 && id <= 14) || id == 55) return 4; // Grass and vertically lit plants.
        if (id == 56) return 5; // Leaves.
        return 1;
    }

    Built build(BlockRenderDispatcher renderer) {
        var vertices = new Vertices();
        var translucents = new Vertices();
        var rotors = new ArrayList<Rotor>();
        var opaqueCameras = new HashMap<BlockPos, IndexRange>();
        var translucentCameras = new HashMap<BlockPos, IndexRange>();
        var pose = new PoseStack();
        var position = new BlockPos.MutableBlockPos();
        var random = RandomSource.create(0);
        ModelBlockRenderer.enableCaching();
        try {
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        position.set(center.minBlockX() + x, center.minBlockY() + y, center.minBlockZ() + z);
                        BlockState state = streamedState(position);
                        var fluid = state.getFluidState();
                        if (!fluid.isEmpty()) {
                            if (fluid.is(FluidTags.WATER)) {
                                int first = translucents.buffer.position();
                                translucents.material = 1;
                                renderer.renderLiquid(position, this, translucents, state, fluid);
                                translucents.removeReverseFluidFaces(first);
                                translucents.material = 0;
                            } else if (fluid.is(FluidTags.LAVA)) {
                                vertices.material = opaqueMaterial(fluid.createLegacyBlock());
                                renderer.renderLiquid(position, this, vertices, state, fluid);
                            } else {
                                renderer.renderLiquid(position, this, translucents, state, fluid);
                            }
                        }
                        if (PortalKinetics.rotor(state)) {
                            int light = getBrightness(LightLayer.BLOCK, position) | getBrightness(LightLayer.SKY, position) << 4;
                            rotors.add(new Rotor(state, new BlockPos(x, y, z), light));
                            continue;
                        }
                        if (state.getRenderShape() != RenderShape.MODEL) {
                            continue;
                        }
                        boolean camera = state.getBlock() instanceof PortalCameraBlock;
                        int opaqueStart = camera ? indexCount(vertices) : 0;
                        int translucentStart = camera ? indexCount(translucents) : 0;
                        vertices.material = opaqueMaterial(state);
                        var model = renderer.getBlockModel(state);
                        ModelData data = model.getModelData(this, position, state, ModelData.EMPTY);
                        random.setSeed(state.getSeed(position));
                        pose.pushPose();
                        pose.translate(x, y, z);
                        for (RenderType layer : model.getRenderTypes(state, random, data)) {
                            if (layer == RenderType.solid() || layer == RenderType.cutout() || layer == RenderType.cutoutMipped()) {
                                renderer.renderBatched(state, position, this, pose, vertices, true, random, data, layer);
                            } else if (layer == RenderType.translucent()) {
                                renderer.renderBatched(state, position, this, pose, translucents, true, random, data, layer);
                            }
                        }
                        pose.popPose();
                        if (camera) {
                            var block = position.immutable();
                            if (indexCount(vertices) > opaqueStart)
                                opaqueCameras.put(block, new IndexRange(opaqueStart, indexCount(vertices)));
                            if (indexCount(translucents) > translucentStart)
                                translucentCameras.put(block, new IndexRange(translucentStart, indexCount(translucents)));
                        }
                    }
                }
            }
            return new Built(vertices.buffer.flip(), translucents.buffer.flip(), List.copyOf(rotors),
                Map.copyOf(opaqueCameras), Map.copyOf(translucentCameras));
        } finally {
            ModelBlockRenderer.clearCache();
        }
    }

    static ByteBuffer buildRotor(BlockState state) {
        var vertices = new Vertices();
        var pose = new PoseStack();
        vertices.material = opaqueMaterial(state);
        switch (state.getValue(BlockStateProperties.AXIS)) {
            case X -> pose.mulPose(Axis.ZN.rotationDegrees(90));
            case Z -> pose.mulPose(Axis.XP.rotationDegrees(90));
            case Y -> { }
        }
        pose.translate(-0.5F, -0.5F, -0.5F);
        var random = RandomSource.create(0);
        for (var model : RotorModels.models(state)) {
            appendModel(vertices, model, null, pose, random, 0);
        }
        return vertices.buffer.flip();
    }

    static BuiltActor buildActor(BlockRenderDispatcher dispatcher, PortalContraptions.Shape shape) {
        var vertices = new Vertices();
        var poses = new PoseStack();
        var random = RandomSource.create(0);
        double radiusSquared = 0;
        for (var part : shape.parts()) {
            var state = Block.stateById(part.state());
            if (state.getRenderShape() != RenderShape.MODEL) continue;
            var position = part.position();
            double x = Math.abs((double) position.getX()) + 1;
            double y = Math.abs((double) position.getY()) + 1;
            double z = Math.abs((double) position.getZ()) + 1;
            radiusSquared = Math.max(radiusSquared, x * x + y * y + z * z);
            poses.pushPose();
            poses.translate(position.getX(), position.getY(), position.getZ());
            vertices.material = opaqueMaterial(state);
            appendModel(vertices, dispatcher.getBlockModel(state), state, poses, random, state.getSeed(position));
            poses.popPose();
        }
        return new BuiltActor(vertices.buffer.flip(), (float) Math.sqrt(radiusSquared));
    }

    static BuiltBogey buildBogey(PortalContraptions.BogeyStyle style) {
        var rest = captureBogey(style, 0);
        if (rest.hasRemaining() && BogeyModels.ANIMATED != null) {
            var animated = PortalBogeyMotion.fit(rest, captureBogey(style, 90), captureBogey(style, 180),
                captureBogey(style, 45), captureBogey(style, 225));
            if (animated != null) return animated;
        }
        float radiusSquared = 0;
        for (int offset = 0; offset < rest.limit(); offset += STRIDE) {
            float x = rest.getFloat(offset);
            float y = rest.getFloat(offset + 4);
            float z = rest.getFloat(offset + 8);
            radiusSquared = Math.max(radiusSquared, x * x + y * y + z * z);
        }
        return new BuiltBogey(rest, (float) Math.sqrt(radiusSquared), false);
    }

    private static ByteBuffer captureBogey(PortalContraptions.BogeyStyle style, float angle) {
        var vertices = new Vertices();
        vertices.material = 1;
        MultiBufferSource collector = layer -> vertices;
        try {
            if (BogeyModels.ANIMATED == null) {
                BogeyModels.CAPTURE.invoke(null, style.style(), style.size(), style.data(), collector);
            } else {
                BogeyModels.ANIMATED.invoke(null, style.style(), style.size(), style.data(), angle, collector);
            }
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not capture Create bogey " + style.style(), failure);
        }
        return vertices.buffer.flip();
    }

    private static final class BogeyModels {
        private static final Method CAPTURE = capture();
        private static final Method ANIMATED = animated();

        private static Method capture() {
            try {
                return Class.forName("me.cortex.voxy.client.compat.create.DistantBogeyMeshes")
                    .getMethod("capture", ResourceLocation.class, ResourceLocation.class, CompoundTag.class, MultiBufferSource.class);
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Could not resolve Voxy's Create bogey capture", failure);
            }
        }

        private static Method animated() {
            try {
                return CAPTURE.getDeclaringClass().getMethod("capture", ResourceLocation.class, ResourceLocation.class,
                    CompoundTag.class, float.class, MultiBufferSource.class);
            } catch (NoSuchMethodException olderVoxy) {
                return null;
            }
        }
    }

    private static void appendModel(Vertices vertices, BakedModel model, BlockState state, PoseStack pose,
                                    RandomSource random, long seed) {
        for (var face : Direction.values()) {
            random.setSeed(seed);
            for (var quad : model.getQuads(state, face, random)) {
                vertices.putBulkData(pose.last(), quad, 1, 1, 1, 0, 0);
            }
        }
        random.setSeed(seed);
        for (var quad : model.getQuads(state, null, random)) {
            vertices.putBulkData(pose.last(), quad, 1, 1, 1, 0, 0);
        }
    }

    private static final class RotorModels {
        private static final Class<?> CREATE;
        private static final Method BAKED;

        static {
            try {
                CREATE = Class.forName("com.simibubi.create.AllPartialModels");
                BAKED = CREATE.getField("SHAFT").getType().getMethod("get");
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Could not resolve Create's baked rotor models", failure);
            }
        }

        private static List<BakedModel> models(BlockState state) {
            return switch (BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath()) {
                case "shaft" -> List.of(model("SHAFT"));
                case "cogwheel" -> List.of(model("COGWHEEL"));
                case "large_cogwheel" -> List.of(model("SHAFTLESS_LARGE_COGWHEEL"), model("COGWHEEL_SHAFT"));
                default -> throw new IllegalArgumentException("No Create rotor model for " + state);
            };
        }

        private static BakedModel model(String field) {
            try {
                return (BakedModel) BAKED.invoke(CREATE.getField(field).get(null));
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Could not read Create model " + field, failure);
            }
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

    private BlockState streamedState(BlockPos position) {
        var section = section(position);
        return Block.stateById(section == null ? 0 : section.brick().paletteIdAt(cell(position)));
    }

    @Override
    public BlockState getBlockState(BlockPos position) {
        // Keep faces beside a housing in the shared capture mesh. Other feeds draw the
        // housing over them, while its own lens can see the floor and walls right up to it.
        var state = streamedState(position);
        return state.getBlock() instanceof PortalCameraBlock ? Blocks.AIR.defaultBlockState() : state;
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
        private int material;

        // Vanilla emits reversed copies of exposed fluid faces for rendering from below.
        // Keep one oriented boundary so the GPU can integrate entry and exit distances.
        private void removeReverseFluidFaces(int start) {
            int quadBytes = STRIDE * 4;
            int end = buffer.position();
            int output = start;
            for (int quad = start; quad < end; quad += quadBytes) {
                int previous = output - quadBytes;
                if (previous >= start && reversesFace(previous, quad)) continue;
                if (output != quad) {
                    for (int i = 0; i < quadBytes; i += Long.BYTES) {
                        buffer.putLong(output + i, buffer.getLong(quad + i));
                    }
                }
                output += quadBytes;
            }
            buffer.position(output);
        }

        private boolean reversesFace(int first, int second) {
            for (int start = 0; start < 4; start++) {
                boolean matches = true;
                for (int corner = 0; corner < 4 && matches; corner++) {
                    int a = first + ((start - corner) & 3) * STRIDE;
                    int b = second + corner * STRIDE;
                    matches = buffer.getLong(a) == buffer.getLong(b) && buffer.getInt(a + 8) == buffer.getInt(b + 8);
                }
                if (matches) return true;
            }
            return false;
        }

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
            buffer.put((byte) material);
        }

        @Override
        public void defaultColor(int red, int green, int blue, int alpha) {}

        @Override
        public void unsetDefaultColor() {}
    }
}
