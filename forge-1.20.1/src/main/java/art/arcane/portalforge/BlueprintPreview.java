package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalBlueprint;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** A small orthographic view of the same local boundary used by the portal. Bake projection on edit. */
final class BlueprintPreview {
    private record Face(Vec3[] vertices, double depth, int shade) {}
    private final List<Face> faces = new ArrayList<>();
    private double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
    private double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;

    BlueprintPreview(PortalBlueprint bp, double yaw, double pitch) {
        var light = new Vec3(-0.4, 0.8, 0.45).normalize();
        BlueprintMesh.emit(bp, (a,b,c,d) -> {
            var normal = b.subtract(a).cross(d.subtract(a));
            if (normal.lengthSqr() < 1e-16) normal = b.subtract(a).cross(c.subtract(a));
            var vertices = new Vec3[]{a,b,c,d};
            double depth = 0;
            for (int i = 0; i < 4; i++) {
                var p = vertices[i].yRot((float) yaw).xRot((float) pitch);
                vertices[i] = p;
                minX = Math.min(minX, p.x); maxX = Math.max(maxX, p.x);
                minY = Math.min(minY, p.y); maxY = Math.max(maxY, p.y);
                depth += p.z;
            }
            int shade = (int)(175 + 65 * normal.normalize().dot(light));
            faces.add(new Face(vertices, depth, shade));
        });
        faces.sort(Comparator.comparingDouble(Face::depth));
    }

    void draw(GuiGraphics g, int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) return;
        g.flush();
        double scale = Math.min(w / Math.max(maxX-minX, 0.001), h / Math.max(maxY-minY, 0.001));
        double ox = x + w * 0.5 - scale * (maxX + minX) * 0.5;
        double oy = y + h * 0.5 + scale * (maxY + minY) * 0.5;
        var matrix = g.pose().last().pose();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.disableCull();
        var buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (var f : faces) {
            for (var p : f.vertices()) buf.vertex(matrix, (float)(ox + scale*p.x), (float)(oy - scale*p.y), 0)
                .color(f.shade, f.shade * 3 / 4, f.shade / 3, 255).endVertex();
        }
        BufferUploader.drawWithShader(buf.end());
        RenderSystem.enableCull();
    }
}
