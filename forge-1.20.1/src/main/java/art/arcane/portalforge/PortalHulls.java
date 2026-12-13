package art.arcane.portalforge;

import art.arcane.portalforge.api.PortalVolume;
import art.arcane.portalforge.api.PortalBlueprint;
import org.joml.Matrix4fc;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.util.HashMap;
import java.util.Map;

import static org.lwjgl.opengl.GL33C.*;

/**
 * Draws the exposed block faces into the aperture mask. Its depth attachment holds the first surface on each ray.
 */
final class PortalHulls implements AutoCloseable {
    private static final long IDLE_FRAMES = 600;
    private static final int[][] FACES = {
        // axis, sign, then the two in-plane axes
        {0, -1, 1, 2}, {0, 1, 1, 2}, {1, -1, 0, 2}, {1, 1, 0, 2}, {2, -1, 0, 1}, {2, 1, 0, 1}};

    private final Map<Object, Mesh> meshes = new HashMap<>();
    private int program;
    private int viewProjection;
    private int origin;
    private int rotation;
    private int wisp;
    private float time;
    private int surfaceTime;
    private record Detailed(Object surface) {}
    private int renderScale;
    private int jitter;
    private int viewId;
    private int parentView, exitPlane, lodStamp, parentDepthClip;
    private long frame;

    /** Binds the hull program. The caller has the mask framebuffer bound and the local depth on unit 0. */
    void begin(Matrix4fc projection, float scale, float jitterX, float jitterY,float time) {
        this.time = time;
        if (program == 0) {
            program = BlissPortalMask.link("volume.vert", "volume.frag");
            viewProjection = glGetUniformLocation(program, "viewProjection");
            wisp = glGetUniformLocation(program,"wisp");
            surfaceTime = glGetUniformLocation(program, "time");
            rotation = glGetUniformLocation(program,"rotation");
            origin = glGetUniformLocation(program, "origin");
            renderScale = glGetUniformLocation(program, "renderScale");
            jitter = glGetUniformLocation(program, "jitter");
            viewId = glGetUniformLocation(program, "viewId");
            glUseProgram(program);
            glUniform1i(glGetUniformLocation(program, "localDepth"), 0);
            glUniform1i(glGetUniformLocation(program, "parentOwners"), 1);
            glUniform1i(glGetUniformLocation(program, "lodDistances"), 2);
            glUniform1i(glGetUniformLocation(program, "parentSurface"), 6);
            parentView = glGetUniformLocation(program, "parentView");
            exitPlane = glGetUniformLocation(program, "exitPlane");
            lodStamp = glGetUniformLocation(program, "lodStamp");
            parentDepthClip = glGetUniformLocation(program, "parentDepthClip");
        }
        glUseProgram(program);
        try (var stack = MemoryStack.stackPush()) {
            glUniformMatrix4fv(viewProjection, false, projection.get(stack.mallocFloat(16)));
        }
        glUniform1ui(parentView, 0);
        glUniform1f(surfaceTime, time);
        glUniform1f(renderScale, scale);
        glUniform2f(jitter, jitterX, jitterY);
    }

    void parent(int id, BlissPortalTerrain.Destination path, int stamp, boolean depthClip) {
        var n = path.clipNormal();
        glUniform1ui(parentView, id);
        glUniform4f(exitPlane, (float)n.x(), (float)n.y(), (float)n.z(), (float)path.eye().subtract(path.exit()).dot(n));
        glUniform1i(lodStamp, stamp);
        glUniform1i(parentDepthClip, depthClip ? 1 : 0);
    }

    /** Draws one volume whose box minimum is at {@code (x, y, z)} relative to the eye. */
    void draw(PortalVolume volume, float x, float y, float z, int id) {
        glUniform3f(wisp,0,0,0);
        glUniform4f(rotation,0,0,0,1);
        draw(meshes.computeIfAbsent(volume, ignored -> build(volume)),x,y,z,id);
    }

    void draw(PortalBlueprint plan, float x, float y, float z, int id, WorkshopView workshop, boolean detailed) {
        var portal = workshop.portal();
        var pose = portal.pose();
        var facet = workshop.facet();
        var edge = portal.edge();
        glUniform3f(wisp,edge.amplitude(),time*edge.speed(),(portal.id().hashCode() & 0xffff)/169f);
        glUniform4f(rotation,(float)pose.x(),(float)pose.y(),(float)pose.z(),(float)pose.w());
        if (edge.isWispy() && detailed && (plan.shape() == PortalBlueprint.Shape.CUBIC || plan.shape() == PortalBlueprint.Shape.VOLUMETRIC)) {
            var key = new Detailed(facet == null ? plan : facet);
            draw(meshes.computeIfAbsent(key,ignored -> detailed(plan,facet)),x,y,z,id);
            return;
        }
        if (facet != null) {
            draw(meshes.computeIfAbsent(facet, ignored -> build(facet.vertices)),x,y,z,id);
            return;
        }
        if (plan.shape() == PortalBlueprint.Shape.VOLUMETRIC) {
            draw(meshes.computeIfAbsent(plan.markers(),ignored -> build(plan.markers())),x,y,z,id);
            return;
        }
        draw(meshes.computeIfAbsent(plan,ignored -> build(plan)),x,y,z,id);
    }

    private void draw(Mesh mesh,float x,float y,float z,int id) {
        mesh.used = frame;
        if (mesh.vertices == 0) return;
        glUniform3f(origin, x, y, z);
        glUniform1ui(viewId, id);
        glBindVertexArray(mesh.vao);
        glDrawArrays(GL_TRIANGLES, 0, mesh.vertices);
    }

    /** Ends a frame and releases meshes for volumes that have not been drawn for a while. */
    void collect() {
        if (meshes.isEmpty()) return;
        frame++;
        var iterator = meshes.values().iterator();
        while (iterator.hasNext()) {
            var mesh = iterator.next();
            if (frame - mesh.used > IDLE_FRAMES) {
                mesh.close();
                iterator.remove();
            }
        }
    }

    private static Mesh build(PortalVolume volume) {
        int vertices = volume.faceCount() * 6;
        var mesh = new Mesh();
        mesh.vertices = vertices;
        if (vertices == 0) return mesh;
        var data = MemoryUtil.memAllocFloat(vertices * 3);
        try {
            int[] size = {volume.sizeX(), volume.sizeY(), volume.sizeZ()};
            int[] cell = new int[3];
            float[][] corners = new float[4][3];
            for (cell[2] = 0; cell[2] < size[2]; cell[2]++) {
                for (cell[1] = 0; cell[1] < size[1]; cell[1]++) {
                    for (cell[0] = 0; cell[0] < size[0]; cell[0]++) {
                        if (!volume.containsLocal(cell[0], cell[1], cell[2])) continue;
                        for (var face : FACES) {
                            int axis = face[0], sign = face[1], u = face[2], v = face[3];
                            int nx = cell[0] + (axis == 0 ? sign : 0);
                            int ny = cell[1] + (axis == 1 ? sign : 0);
                            int nz = cell[2] + (axis == 2 ? sign : 0);
                            if (volume.containsLocal(nx, ny, nz)) continue;
                            float plane = cell[axis] + (sign > 0 ? 1 : 0);
                            for (int corner = 0; corner < 4; corner++) {
                                var point = corners[corner];
                                point[axis] = plane;
                                point[u] = cell[u] + ((corner & 1) == 0 ? 0 : 1);
                                point[v] = cell[v] + ((corner & 2) == 0 ? 0 : 1);
                            }
                            put(data, corners[0]);
                            put(data, corners[1]);
                            put(data, corners[3]);
                            put(data, corners[0]);
                            put(data, corners[3]);
                            put(data, corners[2]);
                        }
                    }
                }
            }
            upload(mesh,data);
        } finally {
            MemoryUtil.memFree(data);
        }
        return mesh;
    }

    /** Subdivide axis-aligned faces in local block units. Adjacent faces sample identical edge vertices. */
    private static Mesh detailed(PortalBlueprint plan, MirrorSurface facet) {
        var vertices = new it.unimi.dsi.fastutil.floats.FloatArrayList();
        BlueprintMesh.Face subdivide = (a,b,c,d) -> {
            var u = b.subtract(a);
            var v = d.subtract(a);
            int cols = Math.max(1,(int)Math.round(u.length()*4));
            int rows = Math.max(1,(int)Math.round(v.length()*4));
            for (int y=0; y<rows; y++) for (int x=0; x<cols; x++) {
                float x0=(float)x/cols, x1=(float)(x+1)/cols, y0=(float)y/rows, y1=(float)(y+1)/rows;
                vertex(vertices,a,u,v,x0,y0); vertex(vertices,a,u,v,x1,y0); vertex(vertices,a,u,v,x1,y1);
                vertex(vertices,a,u,v,x0,y0); vertex(vertices,a,u,v,x1,y1); vertex(vertices,a,u,v,x0,y1);
            }
        };
        if (facet == null) BlueprintMesh.emit(plan,subdivide);
        else {
            var f=facet.vertices.elements();
            for (int i=0; i<facet.vertices.size(); i+=18)
                subdivide.quad(vector(f,i),vector(f,i+3),vector(f,i+6),vector(f,i+15));
        }
        return build(vertices);
    }

    private static net.minecraft.world.phys.Vec3 vector(float[] f,int i) {
        return new net.minecraft.world.phys.Vec3(f[i],f[i+1],f[i+2]);
    }

    private static void vertex(it.unimi.dsi.fastutil.floats.FloatArrayList out,net.minecraft.world.phys.Vec3 a,
                               net.minecraft.world.phys.Vec3 u,net.minecraft.world.phys.Vec3 v,float x,float y) {
        out.add((float)(a.x+u.x*x+v.x*y)); out.add((float)(a.y+u.y*x+v.y*y)); out.add((float)(a.z+u.z*x+v.z*y));
    }

    private static Mesh build(PortalBlueprint blueprint) {
        var faces = new it.unimi.dsi.fastutil.floats.FloatArrayList();
        BlueprintMesh.emit(blueprint,(a,b,c,d) -> {
            for (var v : new net.minecraft.world.phys.Vec3[]{a,b,c,a,c,d}) {
                faces.add((float)v.x); faces.add((float)v.y); faces.add((float)v.z);
            }
        });
        return build(faces);
    }

    private static Mesh build(it.unimi.dsi.fastutil.floats.FloatArrayList faces) {
        var mesh = new Mesh();
        mesh.vertices = faces.size()/3;
        var data = MemoryUtil.memAllocFloat(faces.size());
        try {
            data.put(faces.elements(),0,faces.size());
            upload(mesh,data);
        } finally { MemoryUtil.memFree(data); }
        return mesh;
    }

    private static void upload(Mesh mesh,java.nio.FloatBuffer data) {
        data.flip();
        int previousArray = glGetInteger(GL_ARRAY_BUFFER_BINDING);
        mesh.vao = glGenVertexArrays();
        mesh.buffer = glGenBuffers();
        glBindVertexArray(mesh.vao);
        glBindBuffer(GL_ARRAY_BUFFER, mesh.buffer);
        glBufferData(GL_ARRAY_BUFFER, data, GL_STATIC_DRAW);
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0, 3, GL_FLOAT, false, 12, 0L);
        glBindBuffer(GL_ARRAY_BUFFER, previousArray);
    }

    private static void put(java.nio.FloatBuffer data, float[] point) {
        data.put(point[0]).put(point[1]).put(point[2]);
    }

    @Override
    public void close() {
        meshes.values().forEach(Mesh::close);
        meshes.clear();
        if (program != 0) {
            glDeleteProgram(program);
            program = 0;
        }
    }

    private static final class Mesh {
        private int vao;
        private int buffer;
        private int vertices;
        private long used;

        private void close() {
            if (vao != 0) glDeleteVertexArrays(vao);
            if (buffer != 0) glDeleteBuffers(buffer);
            vao = buffer = 0;
        }
    }
}
