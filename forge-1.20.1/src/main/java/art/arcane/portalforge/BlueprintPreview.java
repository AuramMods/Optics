package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalBlueprint;
import art.arcane.portalforge.api.PortalEdge;
import art.arcane.portalforge.api.WorkshopPose;
import com.mojang.blaze3d.systems.RenderSystem;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryStack;

import java.util.UUID;

import static org.lwjgl.opengl.GL33C.*;

/** Local-space GPU mesh. Turning the preview or editing a wisp only changes uniforms. */
final class BlueprintPreview implements AutoCloseable {
    private static final Vec3 LIGHT = new Vec3(-0.4, 0.8, 0.45).normalize();
    private final PortalBlueprint plan;
    private final float seed;
    private final long opened = Util.getMillis();
    private float halfWidth, halfHeight;
    private int program, vao, buffer, count;
    private int transform, surface, halfSize, wisp;

    BlueprintPreview(PortalBlueprint plan, int hash) {
        this.plan = plan;
        seed = (hash & 0xffff) / 169f;
    }

    private void upload() {
        program = BlissPortalMask.link("workshop_preview.vert", "workshop_preview.frag");
        transform = glGetUniformLocation(program,"transform");
        surface = glGetUniformLocation(program,"surface");
        halfSize = glGetUniformLocation(program,"halfSize");
        wisp = glGetUniformLocation(program,"wisp");
        var data = new FloatArrayList();
        if (plan.planar()) plane(data);
        else BlueprintMesh.emit(plan, (a,b,c,d) -> {
            var u = b.subtract(a);
            var v = d.subtract(a);
            var normal = u.cross(v);
            if (normal.lengthSqr() < 1e-12) normal = u.cross(c.subtract(a));
            float shade = (float)((175 + 65 * normal.normalize().dot(LIGHT)) / 255);
            if (plan.ellipsoid() != null || plan.shape() == PortalBlueprint.Shape.SMOOTH_VOLUMETRIC) {
                quad(data,a,b,c,d,shade);
                return;
            }
            // Spend subdivisions on larger preview faces and bound the mesh for dense voxel structures.
            int perBlock = plan.shape() == PortalBlueprint.Shape.VOLUMETRIC && plan.markers().faceCount() > 2048 ? 1 : 4;
            int cols = Math.max(1, (int)Math.round(u.length()*perBlock));
            int rows = Math.max(1, (int)Math.round(v.length()*perBlock));
            for (int y=0; y<rows; y++) for (int x=0; x<cols; x++) {
                var p = a.add(u.scale((double)x/cols)).add(v.scale((double)y/rows));
                var q = p.add(u.scale(1.0/cols));
                quad(data,p,q,q.add(v.scale(1.0/rows)),p.add(v.scale(1.0/rows)),shade);
            }
        });
        vao = glGenVertexArrays();
        buffer = glGenBuffers();
        glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER,buffer);
        glBufferData(GL_ARRAY_BUFFER,data.toFloatArray(),GL_STATIC_DRAW);
        count = data.size()/6;
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0,3,GL_FLOAT,false,24,0);
        glEnableVertexAttribArray(1);
        glVertexAttribPointer(1,1,GL_FLOAT,false,24,12);
        glEnableVertexAttribArray(2);
        glVertexAttribPointer(2,2,GL_FLOAT,false,24,16);
    }

    private void plane(FloatArrayList data) {
        var m = plan.markers();
        int width = plan.front().getAxis() == net.minecraft.core.Direction.Axis.X ? m.sizeZ() : m.sizeX();
        int height = plan.front().getAxis() == net.minecraft.core.Direction.Axis.Y ? m.sizeZ() : m.sizeY();
        var pose = PortalPose.of(WorkshopView.endpoint(new UUID(0,0), WorkshopPose.atMarkers(plan), plan.front(), width,height),0);
        var u = new Vec3(pose.tangent.x,pose.tangent.y,pose.tangent.z).scale(width * 0.5);
        var v = new Vec3(pose.up.x,pose.up.y,pose.up.z).scale(height * 0.5);
        var center = plan.localCenter();
        if (plan.ellipsoid() != null) {
            u = plan.ellipsoid().surface(u.normalize()).subtract(center);
            v = plan.ellipsoid().surface(v.normalize()).subtract(center);
        }
        halfWidth = (float)u.length(); halfHeight = (float)v.length();
        glUseProgram(program);
        var unitU = u.normalize();
        var unitV = v.normalize();
        glUniform3f(glGetUniformLocation(program,"axisU"),(float)unitU.x,(float)unitU.y,(float)unitU.z);
        glUniform3f(glGetUniformLocation(program,"axisV"),(float)unitV.x,(float)unitV.y,(float)unitV.z);
        for (int corner : new int[]{0,1,3,0,3,2}) {
            float x = ((corner & 1) == 0 ? -1 : 1) * halfWidth;
            float y = ((corner & 2) == 0 ? -1 : 1) * halfHeight;
            vertex(data,center.add(u.scale(x/halfWidth)).add(v.scale(y/halfHeight)),0.78f,x,y);
        }
    }

    private static void quad(FloatArrayList data, Vec3 a, Vec3 b, Vec3 c, Vec3 d,float shade) {
        for (var p : new Vec3[]{a,b,c,a,c,d}) vertex(data,p,shade,0,0);
    }
    private static void vertex(FloatArrayList data, Vec3 p,float shade,float u,float v) {
        data.add((float)p.x); data.add((float)p.y); data.add((float)p.z);
        data.add(shade); data.add(u); data.add(v);
    }

    void draw(GuiGraphics g, int x, int y, int w, int h, double yaw, double pitch, PortalEdge edge) {
        if (w <= 0 || h <= 0) return;
        g.flush();
        int oldProgram = glGetInteger(GL_CURRENT_PROGRAM), oldVao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
        int oldArray = glGetInteger(GL_ARRAY_BUFFER_BINDING), oldDepth = glGetInteger(GL_DEPTH_FUNC);
        boolean cull = glIsEnabled(GL_CULL_FACE), depth = glIsEnabled(GL_DEPTH_TEST), write = glGetBoolean(GL_DEPTH_WRITEMASK);
        try (var stack = MemoryStack.stackPush()) {
            if (program == 0) upload();
            var m = plan.markers();
            var extent = plan.ellipsoid() == null ? new Vec3(m.sizeX(),m.sizeY(),m.sizeZ()).scale(0.5) : plan.ellipsoid().extents();
            var rotation = new Matrix4f().rotationX((float)-pitch).rotateY((float)yaw);
            float rx = 0, ry = 0, rz = 0;
            var p = new Vector3f();
            for (int i=0;i<8;i++) {
                p.set((float)extent.x*((i&1)==0?-1:1),(float)extent.y*((i&2)==0?-1:1),(float)extent.z*((i&4)==0?-1:1));
                rotation.transformDirection(p);
                rx=Math.max(rx,Math.abs(p.x)); ry=Math.max(ry,Math.abs(p.y)); rz=Math.max(rz,Math.abs(p.z));
            }
            float pad = edge.amplitude() * 1.74f + 0.01f;
            float scale = Math.min(w/(2*(rx+pad)),h/(2*(ry+pad)));
            var center = plan.localCenter();
            var matrix = new Matrix4f(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix())
                .mul(g.pose().last().pose()).translate(x+w*0.5f,y+h*0.5f,8).scale(scale,-scale,5/(rz+pad))
                .mul(rotation).translate((float)-center.x,(float)-center.y,(float)-center.z);
            glEnable(GL_DEPTH_TEST); glDepthFunc(GL_LEQUAL); glDepthMask(true); glDisable(GL_CULL_FACE);
            glUseProgram(program);
            glUniformMatrix4fv(transform,false,matrix.get(stack.mallocFloat(16)));
            glUniform1i(surface,plan.planar() ? plan.ellipsoid() == null ? 1 : 2 : 0);
            glUniform2f(halfSize,halfWidth,halfHeight);
            glUniform3f(wisp,edge.amplitude(),(Util.getMillis()-opened)*0.001f*edge.speed(),seed);
            glBindVertexArray(vao);
            glDrawArrays(GL_TRIANGLES,0,count);
        } finally {
            glUseProgram(oldProgram); glBindVertexArray(oldVao); glBindBuffer(GL_ARRAY_BUFFER,oldArray);
            if (cull) glEnable(GL_CULL_FACE);
            if (!depth) glDisable(GL_DEPTH_TEST);
            glDepthFunc(oldDepth); glDepthMask(write);
        }
    }

    public void close() {
        if (program != 0) { glDeleteProgram(program); glDeleteVertexArrays(vao); glDeleteBuffers(buffer); program = 0; }
    }
}
