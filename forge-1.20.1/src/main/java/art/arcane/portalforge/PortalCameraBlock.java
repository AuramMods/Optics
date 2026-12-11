package art.arcane.portalforge;

import art.arcane.portalforge.api.AuthoredPortal;
import art.arcane.portalforge.api.OpticsPortalsApi;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.PushReaction;
import java.util.UUID;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;

/** The lens points along the placing player's look direction. */
final class PortalCameraBlock extends DirectionalBlock {
    PortalCameraBlock(Properties properties) {
        super(properties.pushReaction(PushReaction.BLOCK));
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getNearestLookingDirection());
    }

    static ItemStack boundItem(UUID viewer) {
        var item = new ItemStack(OpticsPortals.CAMERA.get());
        item.getOrCreateTag().putUUID("OpticsViewer", viewer);
        return item;
    }

    static boolean giveBound(ServerPlayer player, UUID viewer) {
        var camera = boundItem(viewer);
        var inventory = player.getInventory();
        if (inventory.contains(camera)) return true;
        int slot = inventory.getFreeSlot();
        if (slot < 0) return false;
        inventory.setItem(slot,camera);
        inventory.setChanged();
        return true;
    }

    static AuthoredPortal viewerAt(ServerLevel level, BlockPos pos) {
        for (var p : OpticsPortalsApi.portals(level.getServer()).authored()) {
            var camera = p.camera();
            if (camera != null && camera.dimension().equals(level.dimension()) && camera.pos().equals(pos)) return p;
        }
        return null;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!(placer instanceof ServerPlayer player) || !PortalAuthoring.mayEdit(player.createCommandSourceStack())
            || stack.getTag() == null || !stack.getTag().hasUUID("OpticsViewer")) return;
        var api = OpticsPortalsApi.portals(player.server);
        var p = api.findAuthored(stack.getTag().getUUID("OpticsViewer")).orElse(null);
        if (p != null && p.kind() == AuthoredPortal.Kind.VIEWER) aim(player, p, pos);
    }

    static void aim(ServerPlayer player, AuthoredPortal viewer, BlockPos pos) {
        var level = player.serverLevel();
        var state = level.getBlockState(pos);
        if (!state.is(OpticsPortals.CAMERA.get())) return;
        level.setBlockAndUpdate(pos, state.setValue(FACING, Direction.getNearest(player.getLookAngle().x,
            player.getLookAngle().y, player.getLookAngle().z)));
        if (viewer == null) {
            player.displayClientMessage(Component.literal("Camera has no viewer"), true);
            return;
        }
        var api = OpticsPortalsApi.portals(player.server);
        api.aimCamera(viewer.id(), new AuthoredPortal.Camera(level.dimension(), pos, player.getYRot(), player.getXRot()));
        player.displayClientMessage(Component.literal("Aimed camera for " + viewer.name()), true);
    }

    @Override
    public void playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (player instanceof ServerPlayer editor && PortalAuthoring.mayEdit(editor.createCommandSourceStack())) {
            var p = viewerAt(editor.serverLevel(), pos);
            if (p != null) {
                if (!giveBound(editor,p.id()))
                    editor.displayClientMessage(Component.literal("Inventory full. Recover the camera from its viewer."), true);
            }
        }
        super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (!state.is(next.getBlock()) && level instanceof ServerLevel serverLevel) {
            var p = viewerAt(serverLevel, pos);
            if (p != null) OpticsPortalsApi.portals(serverLevel.getServer()).aimCamera(p.id(), null);
        }
        super.onRemove(state, level, pos, next, moving);
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return rotate(state, mirror.getRotation(state.getValue(FACING)));
    }
}
