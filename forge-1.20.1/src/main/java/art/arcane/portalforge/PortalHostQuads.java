package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalOutline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.client.model.data.ModelData;
import java.util.ArrayList;
import java.util.List;

/** Recover the winning opaque model face's triangle coverage and its actual, potentially rotated atlas UVs. */
final class PortalHostQuads {
    private PortalHostQuads() {}

    record Quad(float[] vertices, int maskTexture) {}

    static List<Quad> resolve(PortalPair.End end, boolean remote, PortalOutline.Mask mask, PortalMaskTextures textures) {
        var game = Minecraft.getInstance();
        var level = game.level;
        var local = end.opening().origin();
        var mount = end.opening().mount();
        var ship = mount == null ? null : art.arcane.portalforge.api.PortalShips.get(level, mount.vessel());
        if (mount != null && ship == null) return List.of();
        var pos = ship == null ? local : ship.storage(local);
        var face = end.host().face();
        BlockAndTintGetter world = level;
        ModelData data = ModelData.EMPTY;
        if (remote && ship == null) {
            var key = new PortalSection.Key(end.opening().dimension(), SectionPos.asLong(pos));
            if (ClientPortalViews.section(key) == null) return List.of();
            var biome = level.registryAccess().registryOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS);
            world = new PortalTerrainMesh(key, biome, ClientPortalViews.meshEnvironment(key));
        } else {
            var bakedData = level.getModelDataManager().getAt(pos);
            if (bakedData != null) data = bakedData;
        }
        var state = world.getBlockState(pos);
        if (!BuiltInRegistries.BLOCK.getKey(state.getBlock()).equals(end.host().block())
            || !Block.shouldRenderFace(state, world, pos, face, pos.relative(face))) return List.of();
        var model = game.getBlockRenderer().getBlockModel(state);
        data = model.getModelData(world, pos, state, data);
        long seed = state.getSeed(pos);
        var random = RandomSource.create(seed);
        if (!model.getRenderTypes(state, random, data).contains(RenderType.solid())) return List.of();
        var result = new ArrayList<Quad>();
        var pose = PortalPose.of(end, 0, null);
        var offset = state.getOffset(world, pos);
        for (var bucket : new Direction[]{face, null}) {
            random.setSeed(seed);
            for (BakedQuad quad : model.getQuads(state, bucket, random, data, RenderType.solid())) {
                if (quad.getDirection() != face) continue;
                var packed = quad.getVertices();
                var sprite = quad.getSprite();
                var binding = mask instanceof PortalOutline.SpriteMasks sprites ? sprites.forSprite(sprite.contents().name()) : mask;
                int texture = textures.texture(binding);
                if (texture == 0) continue;
                // The vertex shader emits a strip in baked-quad order (0,1,3,2).
                float[] vertices = new float[16];
                boolean onPlane = true;
                for (int i = 0; i < 4; ++i) {
                    int base = i * (packed.length / 4);
                    double x = Float.intBitsToFloat(packed[base]) + offset.x + local.getX() - pose.center.x;
                    double y = Float.intBitsToFloat(packed[base + 1]) + offset.y + local.getY() - pose.center.y;
                    double z = Float.intBitsToFloat(packed[base + 2]) + offset.z + local.getZ() - pose.center.z;
                    if (Math.abs(pose.normal.dot(x, y, z)) > 0.00001) { onPlane = false; break; }
                    vertices[4*i] = (float) pose.tangent.dot(x, y, z);
                    vertices[4*i+1] = (float) pose.up.dot(x, y, z);
                    vertices[4*i+2] = (Float.intBitsToFloat(packed[base+4]) - sprite.getU0()) / (sprite.getU1() - sprite.getU0());
                    vertices[4*i+3] = (Float.intBitsToFloat(packed[base+5]) - sprite.getV0()) / (sprite.getV1() - sprite.getV0());
                }
                if (onPlane) result.add(new Quad(vertices, texture));
            }
        }
        return result;
    }
}
