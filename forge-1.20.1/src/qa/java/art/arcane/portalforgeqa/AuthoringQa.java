package art.arcane.portalforgeqa;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.Objects;
import java.util.UUID;

@Mod("optics_portals_authoring_qa")
public final class AuthoringQa {
    public AuthoringQa() {
        MinecraftForge.EVENT_BUS.addListener(this::exerciseWand);
        var train = new TrainFixture();
        MinecraftForge.EVENT_BUS.addListener(train::register);
        MinecraftForge.EVENT_BUS.addListener(train::tick);
    }

    private void exerciseWand(ServerStartedEvent event) {
        String mode = System.getProperty("optics.authoring.qa", "");
        if (!mode.equals("wand")) {
            return;
        }
        var server = event.getServer();
        var source = server.createCommandSourceStack();
        var dispatcher = server.getCommands().getDispatcher();
        var wand = Objects.requireNonNull(ForgeRegistries.ITEMS.getValue(
            ResourceLocation.tryParse("optics_portals:portal_wand")));
        var alice = new Tester(server.overworld(), "PortalAlice", true);
        var bob = new Tester(server.overworld(), "PortalBob", true);
        var guest = new Tester(server.overworld(), "PortalGuest", false);
        for (Tester player : new Tester[]{alice, bob, guest}) {
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(wand));
        }
        require(dispatcher.getRoot().getChild("optics").canUse(alice.createCommandSourceStack()), "Creative access");
        require(!dispatcher.getRoot().getChild("optics").canUse(guest.createCommandSourceStack()), "Survival command denial");
        require(click(guest, 0, 64, 0) == InteractionResult.FAIL, "Survival wand denial");
        expectConsumed(click(alice, 0, 64, 0));
        expectConsumed(click(bob, 0, 64, 16));
        expectConsumed(click(alice, 0, 66, 1));
        expectConsumed(click(bob, 0, 66, 17));
        alice.setShiftKeyDown(true);
        expectConsumed(click(alice, 0, 64, 4));
        alice.setShiftKeyDown(false);
        expectConsumed(click(alice, 0, 64, 4));
        expectConsumed(click(alice, 0, 66, 5));
        expectConsumed(click(bob, 0, 64, 24));
        expectConsumed(click(bob, 0, 66, 25));
        require(server.getCommands().performPrefixedCommand(source, "optics list") == 1, "Bob's pair only");
        expectConsumed(click(alice, 0, 64, 8));
        expectConsumed(click(alice, 0, 66, 9));
        require(server.getCommands().performPrefixedCommand(source, "optics list") == 2, "Alice's pair after reset");
        System.out.println("OPTICS_AUTHORING_QA wand passed");
    }

    private static InteractionResult click(Tester player, int x, int y, int z) {
        BlockPos wall = new BlockPos(x, y, z);
        var hit = new BlockHitResult(Vec3.atCenterOf(wall), Direction.EAST, wall, false);
        var hand = InteractionHand.MAIN_HAND;
        return player.getItemInHand(hand).useOn(new UseOnContext(player, hand, hit));
    }

    private static void expectConsumed(InteractionResult result) {
        require(result.consumesAction(), "Wand consumes the click");
    }

    private static void require(boolean condition, String name) {
        if (!condition) {
            throw new IllegalStateException("Optics authoring QA failed: " + name);
        }
    }

    private static final class Tester extends FakePlayer {
        private final boolean creative;

        Tester(ServerLevel level, String name, boolean creative) {
            super(level, new GameProfile(UUID.randomUUID(), name));
            this.creative = creative;
        }

        @Override
        public boolean isCreative() {
            return creative;
        }
    }
}
