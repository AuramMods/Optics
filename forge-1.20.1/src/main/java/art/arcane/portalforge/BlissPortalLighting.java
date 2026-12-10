package art.arcane.portalforge;

import art.arcane.optics.stream.EnvironmentState;
import org.joml.Matrix3fc;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryStack;

import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.Objects;

import static org.lwjgl.opengl.GL33C.*;

/** Small per-view lighting table for the main Bliss lighting and translucent passes. */
public final class BlissPortalLighting implements AutoCloseable {
    private static final int COLUMNS = 5;
    private static final int ROWS = BlissPortalMask.MAX_VIEWS + 1;
    private static final EnvironmentState.Color BLACK = new EnvironmentState.Color(0, 0, 0);
    private static final Context CYCLE = new Context(BLACK, 0, BLACK, 0, new Vector3f(), false, 0, 1, 0, BLACK, 0, true);
    private static BlissPortalLighting active;
    private static BlissPortalLighting rendering;

    private final Context[] current = new Context[ROWS];
    private final Context[] resident = new Context[ROWS];
    private int contexts;
    private int owners;
    private int entryDepth;
    private int emptyOwnerTexture;
    private int lodDistance;
    private int lodStamp;

    public void beginFrame() {
        active = null;
        rendering = this;
        lodDistance = lodStamp = 0;
    }

    void voxyDistances(int texture, int stamp) {
        lodDistance = texture;
        lodStamp = stamp;
    }

    public static int lodDistanceTexture() {
        return active == null ? 0 : active.lodDistance;
    }

    public static int lodDistanceStamp() {
        return active == null ? 0 : active.lodStamp;
    }

    void ready(BlissPortalMask.View candidate, Matrix3fc toSource, float scale) {
        var environment = ClientPortalViews.environment(candidate.root().target().id());
        if (environment == null) {
            return;
        }
        var state = environment.state();
        float angle = state.sky().sunAngle();
        var sun = toSource.transform(new Vector3f(-(float) Math.sin(angle), (float) Math.cos(angle), 0.0F));
        current[candidate.id()] = new Context(state.fog().color(), state.fog().end(), state.sky().color(),
            state.lighting().skyFactor(), sun, state.dimension().hasSkyLight(), state.world().ambientLight(), scale,
            state.sky().rain(), state.lighting().blockTint(), state.fog().start(), false);
    }

    void black(BlissPortalMask.View candidate) {
        current[candidate.id()] = CYCLE;
    }

    void publish(BlissPortalMask mask) {
        try {
            if (!Arrays.equals(current, resident)) {
                uploadChanges();
            }
            if (Arrays.stream(current).anyMatch(context -> context != null)) {
                owners = mask.texture();
                entryDepth = mask.entryDepth();
                active = this;
            }
        } finally {
            Arrays.fill(current, null);
        }
    }

    private void uploadChanges() {
        int unpackBuffer = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
        int rowLength = glGetInteger(GL_UNPACK_ROW_LENGTH);
        int skipRows = glGetInteger(GL_UNPACK_SKIP_ROWS);
        int skipPixels = glGetInteger(GL_UNPACK_SKIP_PIXELS);
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
        glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (contexts == 0) {
                contexts = glGenTextures();
                glBindTexture(GL_TEXTURE_2D, contexts);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA32F, COLUMNS, ROWS, 0, GL_RGBA, GL_FLOAT,
                    stack.callocFloat(COLUMNS * ROWS * 4));
            } else {
                glBindTexture(GL_TEXTURE_2D, contexts);
            }
            var row = stack.mallocFloat(COLUMNS * 4);
            for (int index = 1; index < ROWS; index++) {
                Context before = resident[index];
                Context target = current[index];
                if (Objects.equals(before, target)) {
                    continue;
                }
                row.clear();
                if (target == null) {
                    for (int i = 0; i < COLUMNS * 4; i++) {
                        row.put(0.0F);
                    }
                } else {
                    target.write(row);
                }
                glTexSubImage2D(GL_TEXTURE_2D, 0, 0, index, COLUMNS, 1, GL_RGBA, GL_FLOAT, row.flip());
                resident[index] = target;
            }
        } finally {
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, unpackBuffer);
            glPixelStorei(GL_UNPACK_ROW_LENGTH, rowLength);
            glPixelStorei(GL_UNPACK_SKIP_ROWS, skipRows);
            glPixelStorei(GL_UNPACK_SKIP_PIXELS, skipPixels);
        }
    }

    public static boolean available() {
        return active != null;
    }

    public static int ownerTexture() {
        if (active != null) {
            return active.owners;
        }
        return rendering == null ? 0 : rendering.emptyOwners();
    }

    private int emptyOwners() {
        if (emptyOwnerTexture == 0) {
            int previous = glGetInteger(GL_TEXTURE_BINDING_2D);
            int unpackBuffer = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
            emptyOwnerTexture = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, emptyOwnerTexture);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_R32UI, 1, 1, 0, GL_RED_INTEGER, GL_UNSIGNED_INT, 0L);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, unpackBuffer);
            glBindTexture(GL_TEXTURE_2D, previous);
        }
        return emptyOwnerTexture;
    }

    public static int entryDepthTexture() {
        return active == null ? 0 : active.entryDepth;
    }

    public static int contextTexture() {
        return active == null ? 0 : active.contexts;
    }

    @Override
    public void close() {
        if (active == this) {
            active = null;
        }
        if (rendering == this) {
            rendering = null;
        }
        glDeleteTextures(emptyOwnerTexture);
        emptyOwnerTexture = 0;
        glDeleteTextures(contexts);
        contexts = 0;
        Arrays.fill(resident, null);
    }

    private record Context(EnvironmentState.Color fog, float fogEnd, EnvironmentState.Color sky, float skyFactor,
                           Vector3f sun, boolean skylight, float ambient, float scale, float rain,
                           EnvironmentState.Color blockTint, float fogStart, boolean cycle) {
        void write(FloatBuffer row) {
            row.put(fog.red()).put(fog.green()).put(fog.blue()).put(fogEnd);
            row.put(sky.red()).put(sky.green()).put(sky.blue()).put(skyFactor);
            row.put(sun.x).put(sun.y).put(sun.z).put(skylight ? 1.0F : 0.0F);
            row.put(ambient).put(scale).put(rain).put(cycle ? 2.0F : 1.0F);
            row.put(blockTint.red()).put(blockTint.green()).put(blockTint.blue()).put(fogStart);
        }
    }
}
