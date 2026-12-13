package art.arcane.portalforge;

import art.arcane.optics.stream.Brick;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.lang.reflect.Method;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;

final class PortalPackingWorker {
    private static final Method OFFER = find();

    private static Method find() {
        try {
            return Class.forName("art.arcane.auram.compute.ServerSnapshotWorker")
                .getMethod("offerV1", MinecraftServer.class, int.class, boolean.class, boolean.class, Callable.class);
        } catch (ClassNotFoundException | NoSuchMethodException absent) {
            return null;
        }
    }

    static boolean available() { return OFFER != null; }

    @SuppressWarnings("unchecked")
    static Future<Brick> offer(ServerLevel level, boolean firstVisible, boolean pressure, PortalSectionInput input) {
        try {
            int bytes = 96 * 1024 + input.blocks().length; // Detached input and worst-case result palette/storage.
            var chunks = level.getChunkSource();
            boolean busy = pressure || chunks.getPendingTasksCount() > 4 || chunks.getLightEngine().hasLightWork();
            return (Future<Brick>) OFFER.invoke(null, level.getServer(), bytes, firstVisible, busy,
                (Callable<Brick>) input::pack);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot submit portal section to AuramCore", failure);
        }
    }
}
