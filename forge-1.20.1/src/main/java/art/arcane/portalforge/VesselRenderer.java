package art.arcane.portalforge;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.compatibility.SableIrisCompat;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.render.vanilla.VanillaChunkedSubLevelRenderData;
import dev.ryanhcode.sable.sublevel.render.vanilla.VanillaSingleSubLevelRenderData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;

import static org.lwjgl.opengl.GL33C.*;

public final class VesselRenderer {
    private VesselRenderer() {}

    static List<BlockEntity> blocks(UUID id) {
        var game = Minecraft.getInstance();
        var container = SubLevelContainer.getContainer(game.level);
        if (container == null || !(container.getSubLevel(id) instanceof ClientSubLevel ship)) return List.of();
        var blocks = new ArrayList<BlockEntity>();
        for (var holder : ship.getPlot().getLoadedChunks()) {
            var chunk = holder.getChunk();
            if (chunk == null) continue;
            for (var block : chunk.getBlockEntities().values()) {
                if (!block.isRemoved() && game.getBlockEntityRenderDispatcher().getRenderer(block) != null) blocks.add(block);
            }
        }
        return blocks;
    }

    public static boolean split(ClientSubLevel ship) { return crossing(ship) != null; }

    private static ClientShips.Hull crossing(ClientSubLevel ship) {
        var id = ship.getUniqueId();
        return ClientTransit.slice(id) == null ? null : ClientShips.hull(ShipTracking.mesh(id), ship.getLevel().dimension().location());
    }

    public static Iterable<ClientSubLevel> details(Iterable<ClientSubLevel> ships, Vec3 camera, float partial, Matrix4fc view) {
        if (!ClientTransit.active()) return ships;
        var ordinary = new ArrayList<ClientSubLevel>();
        for (var ship : ships) {
            var hull = crossing(ship);
            if (hull == null) ordinary.add(ship);
            else {
                var blocks = blocks(hull.id());
                for (var piece : ClientShips.pieces(hull)) renderDetails(ship, hull, piece, blocks, camera, partial, view);
            }
        }
        return ordinary;
    }

    private static void renderDetails(ClientSubLevel ship, ClientShips.Hull hull, ClientShips.Hull piece, List<BlockEntity> blocks,
                                      Vec3 camera, float partial, Matrix4fc view) {
        if (piece.frame().center().distanceToSqr(camera) > 512 * 512) return;
        var game = Minecraft.getInstance();
        var plane = VesselQuads.plane(piece.cut(), camera, view);
        var buffers = VesselQuads.buffers(game.renderBuffers().bufferSource(), plane, piece.frame() == hull.frame());
        var rotation = new Quaternionf(piece.frame().rotation());
        if (ship.getRenderData() instanceof VanillaSingleSubLevelRenderData) {
            var bounds = ship.getPlot().getBoundingBox();
            var pos = new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ());
            var stack = stack(view, piece.point(Vec3.atLowerCornerOf(pos)).subtract(camera), rotation);
            game.getBlockRenderer().renderSingleBlock(game.level.getBlockState(pos), stack, buffers,
                LevelRenderer.getLightColor(game.level, pos), OverlayTexture.NO_OVERLAY);
        }
        for (var block : blocks) {
            var position = piece.point(Vec3.atLowerCornerOf(block.getBlockPos()));
            if (position.distanceToSqr(camera) > 160 * 160) continue;
            var renderer = game.getBlockEntityRenderDispatcher().getRenderer(block);
            if (renderer != null) renderer.render(block, partial, stack(view, position.subtract(camera), rotation), buffers,
                LevelRenderer.getLightColor(game.level, block.getBlockPos()), OverlayTexture.NO_OVERLAY);
        }
        var mesh = ShipTracking.mesh(ship.getUniqueId());
        for (var track : ClientPortalActors.in(mesh)) {
            var pose = track.interpolate(ClientShips.sampleTime, UnaryOperator.identity());
            var stack = stack(view, piece.point(pose.origin()).subtract(camera), rotation);
            stack.mulPose(pose.rotation());
            for (var part : track.shape().parts()) {
                var pos = part.position();
                stack.pushPose();
                stack.translate(pos.getX(), pos.getY(), pos.getZ());
                game.getBlockRenderer().renderSingleBlock(Block.stateById(part.state()), stack, buffers,
                    LightTexture.pack(pose.light() & 15, pose.light() >>> 4), OverlayTexture.NO_OVERLAY);
                stack.popPose();
            }
        }
        double now = game.level.getGameTime() + partial;
        var relative = new Quaternionf(piece.relativeTo(hull));
        for (var actor : ClientPortalLiving.actors()) {
            if (!mesh.equals(actor.pose.dimension())) continue;
            var entity = game.level.getEntity(actor.pose.entityId());
            if (entity == null || !entity.getUUID().equals(actor.id)) entity = actor.remote(game.level, now);
            if (entity == null || entity == game.getCameraEntity() && game.options.getCameraType().isFirstPerson()) continue;
            var offset = piece.frame().world(actor.position(now)).subtract(camera);
            game.getEntityRenderDispatcher().render(entity, 0, 0, 0, actor.yaw(now), partial, stack(view, offset, relative), buffers,
                LightTexture.pack(actor.pose.light() & 15, actor.pose.light() >>> 4));
        }
    }

    private static PoseStack stack(Matrix4fc view, Vec3 offset, Quaternionf rotation) {
        var stack = new PoseStack();
        stack.last().pose().set(view);
        stack.last().normal().set(new Matrix3f(view));
        stack.translate(offset.x, offset.y, offset.z);
        stack.mulPose(rotation);
        return stack;
    }

    public static int draw(VanillaChunkedSubLevelRenderData data, RenderType layer, ShaderInstance shader,
                           Matrix4f view, double cameraX, double cameraY, double cameraZ) {
        var ship = data.getSubLevel();
        var id = ship.getUniqueId();
        if (ClientTransit.slice(id) == null) return -1;
        var hull = ClientShips.hull(ShipTracking.mesh(id), ship.getLevel().dimension().location());
        if (hull == null || shader.MODEL_VIEW_MATRIX == null) return -1;
        int plane = glGetUniformLocation(shader.getId(), "opticsVesselCut");
        if (plane < 0) return -1;
        var sky = shader.getUniform("SableSkyLightScale");
        if (sky != null) {
            sky.set(ship.getLatestSkyLightScale() / 15f);
            sky.upload();
        }
        boolean clipping = glIsEnabled(GL_CLIP_DISTANCE0);
        int draws = 0;
        try {
            glEnable(GL_CLIP_DISTANCE0);
            for (var piece : ClientShips.pieces(hull)) {
                var normal = piece.frame().localVector(piece.cut().normal());
                var rotation = new Quaternionf(piece.frame().rotation());
                if (shader.CHUNK_OFFSET != null) upload(shader, new Matrix4f(view).rotate(rotation));
                for (var section : data.allRenderSections()) {
                    if (section.getCompiledChunk().isEmpty(layer)) continue;
                    var corner = piece.point(Vec3.atLowerCornerOf(section.getOrigin()));
                    double distance = piece.cut().distance(corner);
                    if (distance < -29 || corner.distanceToSqr(cameraX, cameraY, cameraZ) > 1024 * 1024) continue;
                    var offset = corner.subtract(cameraX, cameraY, cameraZ);
                    if (shader.CHUNK_OFFSET != null) {
                        var local = piece.frame().localVector(offset);
                        shader.CHUNK_OFFSET.set((float) local.x, (float) local.y, (float) local.z);
                        shader.CHUNK_OFFSET.upload();
                    } else {
                        upload(shader, new Matrix4f(view).translate((float) offset.x, (float) offset.y, (float) offset.z).rotate(rotation));
                    }
                    glUniform4f(plane, (float) normal.x, (float) normal.y, (float) normal.z, (float) distance);
                    var buffer = section.getBuffer(layer);
                    buffer.bind();
                    buffer.draw();
                    draws++;
                }
            }
        } finally {
            glUniform4f(plane, 0, 0, 0, 1);
            if (!clipping) glDisable(GL_CLIP_DISTANCE0);
            if (shader.CHUNK_OFFSET != null) {
                shader.CHUNK_OFFSET.set(0f, 0f, 0f);
                shader.CHUNK_OFFSET.upload();
            }
            upload(shader, view);
        }
        return draws;
    }

    private static void upload(ShaderInstance shader, Matrix4f view) {
        shader.MODEL_VIEW_MATRIX.set(view);
        shader.MODEL_VIEW_MATRIX.upload();
        SableIrisCompat.refreshModelMatrices(shader);
    }
}
