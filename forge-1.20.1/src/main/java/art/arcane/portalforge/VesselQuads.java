package art.arcane.portalforge;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;

final class VesselQuads implements VertexConsumer {
    private final VertexConsumer target;
    private final Vector4f plane;
    private final Vertex[] quad = new Vertex[4];
    private final Vertex[] clipped = new Vertex[6];
    private int size;
    private float posX, posY, posZ, texU, texV, normalX, normalY, normalZ;
    private int tint = -1, overlay, light;

    VesselQuads(VertexConsumer target, Vector4f plane) {
        this.target = target;
        this.plane = plane;
    }

    static Vector4f plane(ClientShips.Cut cut, Vec3 camera, Matrix4fc view) {
        var normal = cut.normal();
        var plane = new Vector4f((float) normal.x, (float) normal.y, (float) normal.z, (float) cut.distance(camera));
        return new Matrix4f(view).invert().transpose().transform(plane);
    }

    static MultiBufferSource buffers(MultiBufferSource target, Vector4f plane, boolean primary) {
        return type -> {
            if (type.mode() == VertexFormat.Mode.QUADS) return new VesselQuads(target.getBuffer(type), plane);
            return primary ? target.getBuffer(type) : new VesselQuads(null, plane);
        };
    }

    @Override public VertexConsumer vertex(double horizontal, double vertical, double depth) {
        posX = (float) horizontal;
        posY = (float) vertical;
        posZ = (float) depth;
        return this;
    }
    @Override public VertexConsumer color(int red, int green, int blue, int alpha) {
        tint = red | green << 8 | blue << 16 | alpha << 24;
        return this;
    }
    @Override public VertexConsumer uv(float horizontal, float vertical) { texU = horizontal; texV = vertical; return this; }
    @Override public VertexConsumer overlayCoords(int low, int high) { overlay = low | high << 16; return this; }
    @Override public VertexConsumer uv2(int low, int high) { light = low | high << 16; return this; }
    @Override public VertexConsumer normal(float horizontal, float vertical, float depth) {
        normalX = horizontal;
        normalY = vertical;
        normalZ = depth;
        return this;
    }
    @Override public void defaultColor(int red, int green, int blue, int alpha) { color(red, green, blue, alpha); }
    @Override public void unsetDefaultColor() { tint = -1; }

    @Override public void endVertex() {
        if (target == null) return;
        float distance = plane.x * posX + plane.y * posY + plane.z * posZ + plane.w;
        quad[size++] = new Vertex(posX, posY, posZ, tint, texU, texV, overlay, light, normalX, normalY, normalZ, distance);
        if (size != 4) return;
        size = 0;
        int count = 0;
        var previous = quad[3];
        for (var current : quad) {
            if ((previous.distance < 0) != (current.distance < 0)) clipped[count++] = previous.intersection(current);
            if (current.distance >= 0) clipped[count++] = current;
            previous = current;
        }
        for (int index = 1; index + 1 < count; index += 2) {
            clipped[0].emit(target);
            clipped[index].emit(target);
            clipped[index + 1].emit(target);
            clipped[Math.min(index + 2, count - 1)].emit(target);
        }
    }

    private record Vertex(float posX, float posY, float posZ, int tint, float texU, float texV, int overlay, int light,
                          float normalX, float normalY, float normalZ, float distance) {
        Vertex intersection(Vertex next) {
            float ratio = distance / (distance - next.distance);
            return new Vertex(mix(posX, next.posX, ratio), mix(posY, next.posY, ratio), mix(posZ, next.posZ, ratio),
                blend(tint, next.tint, ratio), mix(texU, next.texU, ratio), mix(texV, next.texV, ratio), overlay,
                blend(light, next.light, ratio), mix(normalX, next.normalX, ratio), mix(normalY, next.normalY, ratio),
                mix(normalZ, next.normalZ, ratio), 0);
        }

        private static int blend(int start, int end, float ratio) {
            if (start == end) return start;
            int result = 0;
            for (int shift = 0; shift < 32; shift += 8)
                result |= Math.round(mix(start >>> shift & 255, end >>> shift & 255, ratio)) << shift;
            return result;
        }

        private static float mix(float start, float end, float ratio) { return start + ratio * (end - start); }

        void emit(VertexConsumer target) {
            target.vertex(posX, posY, posZ, (tint & 255) / 255f, (tint >>> 8 & 255) / 255f,
                (tint >>> 16 & 255) / 255f, (tint >>> 24) / 255f, texU, texV, overlay, light, normalX, normalY, normalZ);
        }
    }
}
