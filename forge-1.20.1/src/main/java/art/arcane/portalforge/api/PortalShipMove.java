package art.arcane.portalforge.api;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.eventbus.api.Event;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import java.util.function.UnaryOperator;

public final class PortalShipMove extends Event {
    private final ServerLevel level;
    private final Set<BlockPos> moved;
    private final UnaryOperator<BlockPos> transform;
    private final Rotation rotation;
    private final Set<UUID> handled = new HashSet<>();

    public PortalShipMove(ServerLevel level, Set<BlockPos> moved, UnaryOperator<BlockPos> transform, Rotation rotation) {
        this.level = level;
        this.moved = Set.copyOf(moved);
        this.transform = transform;
        this.rotation = rotation;
    }

    public ServerLevel level() { return level; }
    public boolean moved(BlockPos storage) { return moved.contains(storage); }
    public BlockPos destination(BlockPos storage) { return transform.apply(storage); }
    public Rotation rotation() { return rotation; }
    public void handled(UUID pair) { handled.add(pair); }
    public boolean isHandled(UUID pair) { return handled.contains(pair); }

    public Quaterniond orientation() {
        return new Quaterniond().rotationY(-rotation.ordinal() * Math.PI / 2);
    }

    public Vec3 vector(Vec3 direction) {
        var rotated = orientation().transform(new Vector3d(direction.x, direction.y, direction.z));
        return new Vec3(rotated.x, rotated.y, rotated.z);
    }

    public Vec3 point(BlockPos support, Vec3 storage) {
        return Vec3.atCenterOf(destination(support)).add(vector(storage.subtract(Vec3.atCenterOf(support))));
    }
}
