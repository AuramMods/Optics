package art.arcane.portalforge;

import com.mojang.logging.LogUtils;
import net.minecraft.Util;
import org.lwjgl.opengl.GL;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;

import static org.lwjgl.opengl.GL33C.*;

public final class PortalLoadTrace {
    static final boolean ENABLED = Boolean.getBoolean("optics.portal.loadTrace");
    private static final ThreadMXBean CPU = ENABLED ? ManagementFactory.getThreadMXBean() : null;
    private static final Path FILE = Path.of("portal-load.csv");
    private static final ArrayDeque<Frame> pending = new ArrayDeque<>();
    private static final ArrayDeque<Frame> free = new ArrayDeque<>();
    private static final StringBuilder batch = new StringBuilder();
    private static CompletableFuture<Void> writer = CompletableFuture.completedFuture(null);
    private static Frame current;
    private static long lastStart, lastCpu;
    private static int serial;

    enum Field {
        demand, sections, arrivals, center, views, visible, held, dirty, building, builds, stale,
        links, bytes, indexBytes, materials, steps, tiles, storage, residentBytes, retainedBytes, reusedMeshes,
        scanNs, meshNs, copyNs, linkNs, targetsNs, maskNs, drawNs, captureNs, shadowNs, lightNs,
        fieldsNs, voxyNs, openNs, translucentNs, actorNs, livingNs, hullNs, prepNs, deferred,
        voxyShadowNs, voxyTranslucentNs, rfNs, vaporNs, weatherNs, rootWaitNs, childWaitNs, refineNs, bogeyNs
    }

    private static final class Frame {
        final long[] fields = new long[Field.values().length];
        final int start, end;
        long time, wall, cpu;
        int id;

        Frame(boolean gpu) {
            start = gpu ? glGenQueries() : 0;
            end = gpu ? glGenQueries() : 0;
        }
    }

    public static void begin() {
        if (!ENABLED) return;
        long now = System.nanoTime();
        long cpu = CPU.isCurrentThreadCpuTimeSupported() ? CPU.getCurrentThreadCpuTime() : 0;
        if (serial == 0) {
            batch.append("frame,timeNs,wallNs,cpuNs,gpuNs");
            for (var field : Field.values()) batch.append(',').append(field);
            batch.append('\n');
        }
        if (current != null) {
            current.wall = now - lastStart;
            current.cpu = cpu - lastCpu;
            pending.add(current);
        }
        while (!pending.isEmpty()) {
            var frame = pending.peek();
            boolean available = frame.end != 0 && glGetQueryObjecti(frame.end, GL_QUERY_RESULT_AVAILABLE) != 0;
            if (!available && frame.end != 0 && pending.size() < 16) break;
            long gpu = available ? glGetQueryObjectui64(frame.end, GL_QUERY_RESULT) - glGetQueryObjectui64(frame.start, GL_QUERY_RESULT) : -1;
            batch.append(frame.id).append(',').append(frame.time).append(',').append(frame.wall).append(',').append(frame.cpu).append(',').append(gpu);
            for (long value : frame.fields) batch.append(',').append(value);
            batch.append('\n');
            free.add(pending.remove());
        }
        if (serial % 32 == 0 && writer.isDone()) flush();
        current = free.poll();
        if (current == null) current = new Frame(GL.getCapabilities().glQueryCounter != 0);
        java.util.Arrays.fill(current.fields, 0);
        current.id = ++serial;
        current.time = lastStart = now;
        lastCpu = cpu;
        if (current.start != 0) glQueryCounter(current.start, GL_TIMESTAMP);
    }

    public static void end() {
        if (ENABLED && current != null && current.end != 0) glQueryCounter(current.end, GL_TIMESTAMP);
    }

    private static void flush() {
        String text = batch.toString();
        batch.setLength(0);
        writer = writer.thenRunAsync(() -> {
            try {
                Files.writeString(FILE, text, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException failure) {
                LogUtils.getLogger().error("Cannot save portal trace", failure);
            }
        }, Util.ioPool());
    }

    public static void close() {
        if (!ENABLED) return;
        if (current != null) pending.add(current);
        pending.addAll(free);
        for (var frame : pending) {
            glDeleteQueries(frame.start);
            glDeleteQueries(frame.end);
        }
        current = null;
        pending.clear();
        free.clear();
        flush();
    }

    static long start() { return ENABLED ? System.nanoTime() : 0; }
    static void elapsed(Field field, long start) { if (ENABLED) add(field, System.nanoTime() - start); }
    static void add(Field field, long value) {
        if (ENABLED && current != null) current.fields[field.ordinal()] += value;
    }
}
