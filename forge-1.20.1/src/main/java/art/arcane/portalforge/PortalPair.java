package art.arcane.portalforge;

import art.arcane.optics.frame.QuarterTurn;
import art.arcane.optics.math.Face;
import art.arcane.optics.portal.PortalDefinition;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.portalforge.api.PortalMotion;
import art.arcane.portalforge.api.PortalMount;
import art.arcane.portalforge.api.PortalPlacement;
import art.arcane.portalforge.api.PortalHostFace;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

/** A linked pair of endpoints, or a mirror when {@code second} is null. */
record PortalPair(End first, End second, PortalAppearance appearance) {
    PortalPair {
        if (second != null && (first.id().equals(second.id()) || first.opening().equals(second.opening()))) {
            throw new IllegalArgumentException("Select two different openings.");
        }
    }

    static PortalPair create(Opening first, Opening second, boolean wispy) {
        return create(first, second, PortalAppearance.defaults(wispy));
    }

    static PortalPair create(Opening first, Opening second, PortalAppearance appearance) {
        return new PortalPair(new End(UUID.randomUUID(), first), new End(UUID.randomUUID(), second), appearance);
    }

    static PortalPair mirror(Opening opening, PortalAppearance appearance) {
        return new PortalPair(new End(UUID.randomUUID(), opening), null, appearance);
    }

    boolean mirror() {
        return second == null;
    }

    boolean faceBound() {
        return first.host() != null || second != null && second.host() != null;
    }

    boolean wispy() {
        return appearance.wispy();
    }

    End end(UUID id) {
        if (first.id().equals(id)) return first;
        return second != null && second.id().equals(id) ? second : null;
    }

    /** The endpoint seen through {@code id}: the other end, or the mirror itself. */
    End target(UUID id) {
        if (second == null) return first;
        return first.id().equals(id) ? second : first;
    }

    PortalPair with(End end) {
        if (first.id().equals(end.id())) return new PortalPair(end, second, appearance);
        if (second != null && second.id().equals(end.id())) return new PortalPair(first, end, appearance);
        throw new IllegalArgumentException("The endpoint does not belong to this pair.");
    }

    CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.put("first", first.save());
        if (second != null) tag.put("second", second.save());
        else tag.putBoolean("mirror", true);
        tag.putBoolean("wispy", wispy());
        if (appearance.needsExtension()) tag.put("appearance", appearance.save());
        return tag;
    }

    static PortalPair load(CompoundTag tag) {
        End second = tag.getBoolean("mirror") ? null : End.load(tag.getCompound("second"));
        return new PortalPair(End.load(tag.getCompound("first")), second, PortalAppearance.load(tag));
    }

    record Opening(ResourceLocation dimension, BlockPos origin, Direction facing, int width, int height, PortalMount mount) {
        static final int MAX_SIDE = 64;

        Opening(ResourceLocation dimension, BlockPos origin, Direction facing, int width, int height) {
            this(dimension, origin, facing, width, height, null);
        }

        Opening {
            origin = origin.immutable();
            if (facing == null || !facing.getAxis().isHorizontal()
                || width < 1 || height < 1 || width > MAX_SIDE || height > MAX_SIDE) {
                throw new IllegalArgumentException("Use a wall-facing opening between 1 × 1 and 64 × 64 blocks.");
            }
        }

        static Opening between(ResourceLocation dimension, Direction facing, BlockPos a, BlockPos b) {
            Direction.Axis axis = facing.getAxis();
            if (!axis.isHorizontal() || a.get(axis) != b.get(axis)) {
                throw new IllegalArgumentException("Choose two corners on the same wall plane.");
            }
            BlockPos minimum = new BlockPos(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()),
                Math.min(a.getZ(), b.getZ()));
            long columns = axis == Direction.Axis.X ? Math.abs((long) a.getZ() - b.getZ())
                : Math.abs((long) a.getX() - b.getX());
            long rows = Math.abs((long) a.getY() - b.getY());
            if (columns >= MAX_SIDE || rows >= MAX_SIDE) {
                throw new IllegalArgumentException("Each opening can be at most 64 blocks wide and high.");
            }
            return new Opening(dimension, minimum, facing, (int) columns + 1, (int) rows + 1);
        }

        PortalDefinition definition(UUID id, UUID target) {
            return definition(id, target, ShapeDescriptor.FULL);
        }

        /** The anchor definition. A null target, or a target equal to {@code id}, makes a mirror. */
        PortalDefinition definition(UUID id, UUID target, ShapeDescriptor shape) {
            Face normal = Face.closest(facing.getStepX(), facing.getStepY(), facing.getStepZ());
            var builder = PortalDefinition.builder().id(id).facing(normal)
                .origin(origin.getX(), origin.getY(), origin.getZ()).size(width, height).shape(shape);
            return (target == null || target.equals(id) ? builder.mirror(QuarterTurn.DEGREES_0) : builder.linkTo(target)).build();
        }

        BlockPos farCorner() {
            return facing.getAxis() == Direction.Axis.X ? origin.offset(0, height - 1, width - 1)
                : origin.offset(width - 1, height - 1, 0);
        }

        String describe() {
            return "%s %s facing %s (%d × %d)".formatted(dimension, origin.toShortString(), facing, width, height);
        }
    }

    record End(UUID id, Opening opening, PortalMotion motion, PortalHostFace host, art.arcane.portalforge.api.PortalFrame frame) {
        End(UUID id, Opening opening, PortalMotion motion, PortalHostFace host) {
            this(id, opening, motion, host, null);
        }

        End mounted(PortalMount mount) {
            if (mount == null) return this;
            return new End(id, new Opening(opening.dimension(), opening.origin(), opening.facing(), opening.width(),
                opening.height(), mount), motion, host);
        }

        End(UUID id, Opening opening, PortalMotion motion) {
            this(id, opening, motion, null);
        }

        End {
            if (motion == null) motion = PortalMotion.REST;
        }

        End(UUID id, Opening opening) {
            this(id, opening, PortalMotion.REST);
        }

        static End onFace(UUID id, ResourceLocation dimension, BlockPos pos, PortalHostFace host) {
            var face = host.face();
            var anchor = face.getAxis().isVertical() ? Direction.SOUTH : face;
            var opening = new Opening(dimension, pos, anchor, 1, 1);
            var pose = new PortalPlacement(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5,
                0, -90 * face.getStepY(), 0);
            return new End(id, opening, PortalMotion.hold(pose), host);
        }

        End withMotion(PortalMotion next) {
            if (host != null) throw new IllegalArgumentException("Move the endpoint off its host before animating it.");
            return new End(id, opening, next);
        }

        /** Block used to request scene data. Rotating around the pivot does not move the requested region. */
        BlockPos sceneBlock(double tick) {
            if (frame != null) {
                var center = PortalPose.of(this, tick).center;
                return BlockPos.containing(center.x, center.y, center.z);
            }
            if (motion.isRest()) return opening.origin();
            var pose = motion.at(tick);
            return opening.origin().offset(net.minecraft.util.Mth.floor(0.5 + pose.x()),
                net.minecraft.util.Mth.floor(0.5 + pose.y()), net.minecraft.util.Mth.floor(0.5 + pose.z()));
        }

        CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("id", id);
            tag.putString("dimension", opening.dimension().toString());
            tag.put("origin", NbtUtils.writeBlockPos(opening.origin()));
            tag.putString("facing", opening.facing().getName());
            tag.putInt("width", opening.width());
            tag.putInt("height", opening.height());
            if (opening.mount() != null) opening.mount().save(tag);
            if (host != null) {
                tag.putString("hostBlock", host.block().toString());
                tag.putString("hostFace", host.face().getName());
            }
            if (!motion.isRest()) tag.put("motion", PortalCodecs.saveMotion(motion));
            return tag;
        }

        static End load(CompoundTag tag) {
            Direction facing = Direction.byName(tag.getString("facing"));
            if (facing == null) {
                throw new IllegalArgumentException("Invalid stored portal direction");
            }
            var motion = tag.contains("motion", Tag.TAG_COMPOUND) ? PortalCodecs.loadMotion(tag.getCompound("motion"))
                : PortalMotion.REST;
            var host = tag.contains("hostBlock") ? new PortalHostFace(ResourceLocation.tryParse(tag.getString("hostBlock")),
                Direction.byName(tag.getString("hostFace"))) : null;
            return new End(tag.getUUID("id"), new Opening(ResourceLocation.tryParse(tag.getString("dimension")),
                NbtUtils.readBlockPos(tag.getCompound("origin")), facing, tag.getInt("width"), tag.getInt("height"),
                PortalMount.load(tag)), motion, host);
        }
    }
}
