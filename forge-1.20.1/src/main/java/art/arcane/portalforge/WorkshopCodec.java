package art.arcane.portalforge;

import art.arcane.portalforge.api.AuthoredPortal;
import art.arcane.portalforge.api.PortalBlueprint;
import art.arcane.portalforge.api.PortalVolume;
import art.arcane.portalforge.api.PortalEdge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;

final class WorkshopCodec {
    static CompoundTag blueprint(PortalBlueprint b) {
        var tag = new CompoundTag();
        var v = b.markers();
        tag.putString("dimension", v.dimension().location().toString());
        tag.putLong("origin", v.origin().asLong());
        tag.putIntArray("size", new int[]{v.sizeX(), v.sizeY(), v.sizeZ()});
        tag.putLongArray("cells", v.toLongArray());
        tag.putString("shape", b.shape().name());
        tag.putString("front", b.front().getName());
        return tag;
    }

    static PortalBlueprint blueprint(CompoundTag tag) {
        var size = tag.getIntArray("size");
        if (size.length != 3) throw new IllegalArgumentException("Invalid workshop dimensions.");
        var volume = PortalVolume.fromLongArray(ResourceKey.create(Registries.DIMENSION,
            new ResourceLocation(tag.getString("dimension"))), BlockPos.of(tag.getLong("origin")), size[0], size[1],
            size[2], tag.getLongArray("cells"));
        return new PortalBlueprint(volume, PortalBlueprint.Shape.valueOf(tag.getString("shape")), Direction.byName(tag.getString("front")));
    }

    static CompoundTag save(AuthoredPortal p) {
        var tag = blueprint(p.blueprint());
        tag.putUUID("id", p.id());
        tag.putString("name", p.name());
        tag.putString("kind", p.kind().name());
        tag.putBoolean("traversal", p.traversal());
        tag.putFloat("amplitude", p.edge().amplitude());
        tag.putFloat("speed", p.edge().speed());
        tag.putLong("revision", p.revision());
        if (p.peer() != null) tag.putUUID("peer", p.peer());
        if (p.camera() != null) {
            var cam = new CompoundTag();
            cam.putString("dimension", p.camera().dimension().location().toString());
            cam.putLong("position", p.camera().pos().asLong());
            cam.putFloat("yaw", p.camera().yaw());
            cam.putFloat("pitch", p.camera().pitch());
            tag.put("camera", cam);
        }
        return tag;
    }

    static AuthoredPortal read(CompoundTag tag) {
        var cam = tag.getCompound("camera");
        var camera = cam.isEmpty() ? null : new AuthoredPortal.Camera(ResourceKey.create(Registries.DIMENSION,
            new ResourceLocation(cam.getString("dimension"))), BlockPos.of(cam.getLong("position")), cam.getFloat("yaw"), cam.getFloat("pitch"));
        return new AuthoredPortal(tag.getUUID("id"), tag.getString("name"), AuthoredPortal.Kind.valueOf(tag.getString("kind")),
            blueprint(tag), tag.getBoolean("traversal"), new PortalEdge(tag.getFloat("amplitude"), tag.getFloat("speed")),
            tag.hasUUID("peer") ? tag.getUUID("peer") : null, camera, tag.getLong("revision"));
    }
}
