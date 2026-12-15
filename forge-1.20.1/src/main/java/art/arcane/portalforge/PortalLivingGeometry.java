package art.arcane.portalforge;

import art.arcane.optics.math.Vec3d;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.irisshaders.batchedentityrendering.impl.WrappableRenderType;
import net.irisshaders.iris.texture.pbr.PBRTextureManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import org.joml.FrustumIntersection;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import org.lwjgl.system.MemoryUtil;

import static org.lwjgl.opengl.GL45C.*;

/** Captures textured model quads once per visible actor per presentation, through its normal Forge renderer. */
final class PortalLivingGeometry implements AutoCloseable {
    private static final boolean PROBE = Boolean.getBoolean("optics.portal.entityProbe");
    private record Part(UUID id, BlockPos pos) {}
    private record Visual(Object key, Vec3 position, ClientShips.Hull piece, org.joml.AxisAngle4f rotation,
                          LivingEntity entity, BlockEntity block, int light) {}
    private final Map<Object, Model> models = new HashMap<>();
    private final Map<ResourceLocation, List<Visual>> visuals = new HashMap<>();
    private final Map<RenderType, Optional<ResourceLocation>> textures = new WeakHashMap<>();
    private int frame;

    void beginFrame() {
        frame++;
        visuals.clear();
        models.values().removeIf(model -> {
            if (frame - model.drawn <= 120) return false;
            model.close();
            return true;
        });
    }

    boolean hasActors(ResourceLocation dimension) {
        for (var actor : ClientPortalLiving.actors()) if (actor.pose.dimension().equals(dimension)
            || ClientShips.hull(actor.pose.dimension(), dimension) != null) return true;
        return ClientShips.ships().values().stream().anyMatch(ship -> ship.world().equals(dimension));
    }

    private List<Visual> collect(ResourceLocation dimension) {
        var result = new ArrayList<Visual>();
        var game = Minecraft.getInstance();
        float partial = game.getFrameTime();
        double now = game.level.getGameTime() + partial;
        for (var actor : ClientPortalLiving.actors()) {
            var carrier = ClientShips.hull(actor.pose.dimension(), dimension);
            if (carrier == null && !actor.pose.dimension().equals(dimension)) continue;
            var local = actor.local(game.level);
            var entity = local == null ? actor.remote(game.level, now) : local;
            if (entity == null) continue;
            var position = local == null ? actor.position(now) : local.getPosition(partial);
            for (var piece : ClientShips.pieces(carrier)) {
                result.add(new Visual(actor.id, piece == null ? position : piece.frame().world(position), piece,
                    piece == null || piece.cut() == null ? null : ClientShips.axis(piece.relativeTo(carrier)), entity, null,
                    LightTexture.pack(actor.pose.light() & 15, actor.pose.light() >>> 4)));
            }
        }
        if (!game.level.dimension().location().equals(dimension)) return result;
        int remaining = 256;
        for (var carrier : ClientShips.ships().values()) {
            if (!carrier.world().equals(dimension)) continue;
            for (var block : VesselRenderer.blocks(carrier.id())) {
                if (PortalKinetics.rotor(block.getBlockState())) continue;
                var pos = block.getBlockPos();
                int light = net.minecraft.client.renderer.LevelRenderer.getLightColor(game.level, pos);
                for (var piece : ClientShips.pieces(carrier)) {
                    result.add(new Visual(new Part(carrier.id(), pos), piece.point(Vec3.atLowerCornerOf(pos)), piece,
                        piece.rotation(), null, block, light));
                }
                if (--remaining == 0) return result;
            }
        }
        return result;
    }

    int draw(ResourceLocation dimension, Vec3d eye, BlissPortalTerrain.Destination scene, FrustumIntersection frustum,
             PortalCreateGeometry.Program program, PortalTerrainCache cache, boolean sampleSpecular) {
        var game = Minecraft.getInstance();
        float partial = game.getFrameTime();
        int draws = 0;
        int previousTexture = glGetIntegeri(GL_TEXTURE_BINDING_2D, 0);
        int specularUnit = BlissPortalTerrain.SPECULAR_UNIT;
        int previousSpecular = sampleSpecular ? glGetIntegeri(GL_TEXTURE_BINDING_2D, specularUnit) : 0;
        try {
            for (var actor : visuals.computeIfAbsent(dimension, this::collect)) {
                var pos = actor.position();
                float x = (float) (pos.x - eye.x());
                float y = (float) (pos.y - eye.y());
                float z = (float) (pos.z - eye.z());
                var entity = actor.entity();
                float r = entity == null ? 4 : Math.max(entity.getBbWidth(), entity.getBbHeight()) + 1;
                if (!frustum.testAab(x - r, y - r, z - r, x + r, y + r, z + r)) continue;
                if (scene != null) {
                    var normal = scene.clipNormal();
                    float exit = (float) ((pos.x - scene.exit().x()) * normal.x() + (pos.y - scene.exit().y()) * normal.y()
                        + (pos.z - scene.exit().z()) * normal.z());
                    if (exit > r * 2) continue;
                    glUniform4f(program.exitPlane(), (float) normal.x(), (float) normal.y(), (float) normal.z(), exit);
                }
                Model model = models.get(actor.key());
                if (model == null || model.drawn != frame) {
                    boolean cold = model == null;
                    if (cold && !PortalFrameBudget.FRAME.take(PortalFrameBudget.Work.ACTOR, 0)) continue;
                    try {
                        if (cold) models.put(actor.key(), model = new Model());
                        model.drawn = frame;
                        model.prepare(actor, partial, textures, cache);
                    } finally {
                        if (cold) PortalFrameBudget.FRAME.finish();
                    }
                }
                ClientShips.Cut.apply(program.cut(), actor.piece() == null ? null : actor.piece().cut(), pos.x, pos.y, pos.z);
                var rotation = actor.rotation();
                glUniform1i(program.rotating(), rotation == null ? 0 : 3);
                if (rotation != null) glUniform4f(program.rotor(), rotation.x, rotation.y, rotation.z, rotation.angle);
                glUniform3f(program.sectionOffset(), x, y, z);
                for (var batch : model.layers.entrySet()) {
                    var layer = batch.getValue();
                    if (layer.indices == 0) continue;
                    boolean cold = !layer.loaded || sampleSpecular && !layer.specular;
                    if (cold && !PortalFrameBudget.FRAME.take(PortalFrameBudget.Work.ACTOR, 0)) continue;
                    try {
                        int texture = game.getTextureManager().getTexture(batch.getKey()).getId();
                        if (sampleSpecular) {
                            var pbr = PBRTextureManager.INSTANCE.getOrLoadHolder(texture);
                            glBindTextureUnit(specularUnit, pbr.specularTexture().getId());
                            layer.specular = true;
                        }
                        glBindTextureUnit(0, texture);
                        layer.loaded = true;
                    } finally {
                        if (cold) PortalFrameBudget.FRAME.finish();
                    }
                    layer.mesh.draw(0, layer.indices);
                    draws++;
                }
            }
        } finally {
            if (sampleSpecular) glBindTextureUnit(specularUnit, previousSpecular);
            glBindTextureUnit(0, previousTexture);
        }
        if (PROBE && scene != null && frame % 60 == 0)
            com.mojang.logging.LogUtils.getLogger().info("Optics living models dimension={} draws={} gl={}", dimension, draws, glGetError());
        return draws;
    }

    @Override public void close() {
        models.values().forEach(Model::close);
        models.clear();
        visuals.clear();
        textures.clear();
    }

    private static final class Model implements AutoCloseable {
        private static final Field RENDER_SHADOW = ObfuscationReflectionHelper.findField(
            net.minecraft.client.renderer.entity.EntityRenderDispatcher.class, "f_114368_");
        int drawn = -1;
        final Map<ResourceLocation, Layer> layers = new LinkedHashMap<>();

        void prepare(Visual visual, float partial, Map<RenderType, Optional<ResourceLocation>> textures,
                     PortalTerrainCache cache) {
            for (var layer : layers.values()) layer.clear();
            MultiBufferSource buffers = type -> {
                while (type instanceof WrappableRenderType wrapped) type = wrapped.unwrap();
                if (type.mode() != VertexFormat.Mode.QUADS || type.format() != DefaultVertexFormat.NEW_ENTITY
                    && type.format() != DefaultVertexFormat.BLOCK) return Layer.IGNORED;
                var texture = textures.computeIfAbsent(type, Materials::texture);
                return texture.isPresent() ? layers.computeIfAbsent(texture.get(), ignored -> new Layer()) : Layer.IGNORED;
            };
            if (visual.block() != null) {
                var renderer = Minecraft.getInstance().getBlockEntityRenderDispatcher().getRenderer(visual.block());
                if (renderer != null) renderer.render(visual.block(), partial, new PoseStack(), buffers, visual.light(), OverlayTexture.NO_OVERLAY);
            } else capture(visual.entity(), partial, buffers, visual.light());
            layers.values().removeIf(layer -> {
                if (layer.vertices != null && layer.vertices.position() != 0) {
                    layer.upload(cache);
                    return false;
                }
                layer.close();
                return true;
            });
        }

        private void capture(LivingEntity entity, float partial, MultiBufferSource buffers, int light) {
            var dispatcher = Minecraft.getInstance().getEntityRenderDispatcher();
            // EMF/ETF establish and clear the active animation/model in dispatcher hooks.
            // Suppress the vanilla ground shadow here; Optics draws destination shadow geometry separately.
            boolean shadows;
            try { shadows = RENDER_SHADOW.getBoolean(dispatcher); }
            catch (IllegalAccessException e) { throw new IllegalStateException("Cannot read entity shadow state", e); }
            dispatcher.setRenderShadow(false);
            try {
                dispatcher.render(entity, 0, 0, 0, net.minecraft.util.Mth.rotLerp(partial, entity.yRotO, entity.getYRot()),
                    partial, new PoseStack(), buffers, light);
            } finally {
                dispatcher.setRenderShadow(shadows);
            }
        }

        @Override public void close() { layers.values().forEach(Layer::close); }
    }

    // A RenderType may select a skin, an armor sheet, the item atlas or a mod texture. Query its texture
    // shard without running setupRenderState, which would replace the active portal program and depth state.
    private static final class Materials {
        static final Class<?> COMPOSITE;
        static final Field STATE, TEXTURE;
        static final Method RESOURCE;
        static {
            try { COMPOSITE = Class.forName(RenderType.class.getName() + "$CompositeRenderType"); }
            catch (ClassNotFoundException e) { throw new IllegalStateException(e); }
            STATE = ObfuscationReflectionHelper.findField(COMPOSITE, "f_110511_");
            TEXTURE = ObfuscationReflectionHelper.findField(RenderType.CompositeState.class, "f_110576_");
            RESOURCE = ObfuscationReflectionHelper.findMethod(RenderStateShard.EmptyTextureStateShard.class, "m_142706_");
        }
        @SuppressWarnings("unchecked")
        static Optional<ResourceLocation> texture(RenderType type) {
            if (!COMPOSITE.isInstance(type)) return Optional.empty();
            try { return (Optional<ResourceLocation>) RESOURCE.invoke(TEXTURE.get(STATE.get(type))); }
            catch (ReflectiveOperationException e) { throw new IllegalStateException("Cannot read entity layer texture", e); }
        }
    }

    private static final class Layer implements VertexConsumer, AutoCloseable {
        static final Layer IGNORED = new Layer();
        ByteBuffer vertices;
        PortalTerrainCache.GpuMesh mesh;
        boolean loaded, specular;
        int indices, color = -1, light, normal;
        float x, y, z, u, v;
        void clear() { if (vertices != null) vertices.clear(); indices = 0; }
        void upload(PortalTerrainCache cache) {
            if (vertices == null || vertices.position() == 0) return;
            vertices.flip();
            indices = vertices.remaining() / (PortalTerrainMesh.STRIDE * 4) * 6;
            mesh = cache.streamEntity(mesh, vertices);
        }
        @Override public VertexConsumer vertex(double x, double y, double z) {
            this.x = (float) x;
            this.y = (float) y;
            this.z = (float) z;
            return this;
        }
        @Override public VertexConsumer uv(float u, float v) {
            this.u = u;
            this.v = v;
            return this;
        }
        @Override public VertexConsumer color(int red, int green, int blue, int alpha) {
            color = red | green << 8 | blue << 16 | alpha << 24;
            return this;
        }
        @Override public VertexConsumer overlayCoords(int u, int v) { return this; }
        @Override public VertexConsumer uv2(int block, int sky) {
            light = block | sky << 16;
            return this;
        }
        @Override public VertexConsumer normal(float x, float y, float z) {
            normal = (Math.round(x * 127) & 255) | (Math.round(y * 127) & 255) << 8 | (Math.round(z * 127) & 255) << 16;
            return this;
        }
        @Override public void endVertex() {
            if (this == IGNORED) return;
            if (vertices == null) vertices = MemoryUtil.memAlloc(4096).order(ByteOrder.LITTLE_ENDIAN);
            if (vertices.remaining() < PortalTerrainMesh.STRIDE)
                vertices = MemoryUtil.memRealloc(vertices, vertices.capacity() * 2).order(ByteOrder.LITTLE_ENDIAN);
            vertices.putFloat(x).putFloat(y).putFloat(z).putInt(color).putFloat(u).putFloat(v).putInt(light).putInt(normal);
        }
        @Override public void defaultColor(int r, int g, int b, int a) { color(r,g,b,a); }
        @Override public void unsetDefaultColor() { color = -1; }
        @Override public void close() {
            if (mesh != null) mesh.release();
            MemoryUtil.memFree(vertices);
        }
    }
}
