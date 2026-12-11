package art.arcane.portalforge;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

import java.util.List;

final class PortalWand extends Item {
    private final PortalAuthoring authoring;

    PortalWand(PortalAuthoring authoring) {
        super(new Properties().stacksTo(1));
        this.authoring = authoring;
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (context.getPlayer() instanceof ServerPlayer player) {
            if (!canUse(player)) {
                return InteractionResult.FAIL;
            }
            if (!player.isShiftKeyDown() && OpticsPortals.workshop().use(player, context.getClickedPos(), context.getClickedFace()))
                return InteractionResult.CONSUME;
            if (player.isShiftKeyDown()) {
                authoring.reset(player);
            } else {
                authoring.select(player, context.getClickedPos(), context.getClickedFace());
            }
        }
        return InteractionResult.sidedSuccess(context.getLevel().isClientSide);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!player.isShiftKeyDown()) {
            if (player instanceof ServerPlayer editor && PortalAuthoring.mayEdit(editor.createCommandSourceStack())
                && OpticsPortals.workshop().use(editor, null, null)) return InteractionResultHolder.consume(stack);
            return InteractionResultHolder.pass(stack);
        }
        if (player instanceof ServerPlayer serverPlayer) {
            if (!canUse(serverPlayer)) {
                return InteractionResultHolder.fail(stack);
            }
            authoring.reset(serverPlayer);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    private static boolean canUse(ServerPlayer player) {
        if (PortalAuthoring.mayEdit(player.createCommandSourceStack())) {
            return true;
        }
        player.displayClientMessage(Component.translatable("item.optics_portals.portal_wand.denied"), true);
        return false;
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.optics_portals.portal_wand.selection").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("item.optics_portals.portal_wand.reset").withStyle(ChatFormatting.GRAY));
    }
}
