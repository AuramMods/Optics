package art.arcane.portalforgeqa;

import art.arcane.portalforge.api.OpticsPortalsApi;
import art.arcane.portalforge.api.PortalEdge;
import art.arcane.portalforge.api.PortalOpening;
import art.arcane.portalforge.api.PortalPlacement;
import art.arcane.portalforge.api.PortalRenderStyle;
import art.arcane.portalforge.api.PortalInstability;
import art.arcane.portalforge.api.PortalShape;
import art.arcane.portalforge.api.PortalVolume;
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
        if (mode.equals("workshop-restart")) WorkshopStateQa.exercise(event.getServer(), true);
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
        require(!dispatcher.getRoot().getChild("optics").getChild("style").canUse(alice.createCommandSourceStack().withPermission(0)),
            "Creative without operator permission cannot change styles");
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
        BlueprintQa.run(server.overworld());
        WorkshopStateQa.exercise(server, false);
        WorkshopGripProbe.run(alice,bob);
        WorkshopStateQa.cameraBlocks(alice,new Tester(server.getLevel(net.minecraft.world.level.Level.NETHER),"CameraTester",true));
        exerciseApi(server.overworld());
        System.out.println("OPTICS_AUTHORING_QA wand passed");
    }

    // Runs as an external Forge mod against the remapped Java 17 release artifact.
    private static void exerciseApi(ServerLevel level) {
        var portals = OpticsPortalsApi.portals(level.getServer());
        var entry = new PortalOpening(level.dimension(), new BlockPos(64, 80, 0), Direction.SOUTH, 3, 4);
        var pair = portals.link(entry, entry.movedTo(new BlockPos(96, 80, 0)),
            PortalShape.ellipse(1, 0.55).sheared(0.3), PortalEdge.PLAIN);
        var exit = pair.second().id();
        var tilt = PortalPlacement.offset(0, 3.5, 0).withRotation(45, 19, 0);
        var moving = portals.animate(exit, tilt, 100);
        require(moving.second().placementAt(portals.gameTime() + 100).equals(tilt), "animated exit");
        var mirror = portals.mirror(entry.movedTo(new BlockPos(80, 80, 0)));
        require(mirror.isMirror() && mirror.target(mirror.first().id()).equals(mirror.first()), "mirror");
        level.setBlockAndUpdate(entry.origin(), net.minecraft.world.level.block.Blocks.DIAMOND_ORE.defaultBlockState());
        var attached = portals.attachFace(mirror.first().id(), level.dimension(), entry.origin(), Direction.UP);
        require(attached.first().host().face() == Direction.UP && attached.isMirror(), "attached micro mirror");
        var cells = PortalVolume.of(level.dimension(), java.util.List.of(entry.origin(), entry.origin().above()));
        var house = portals.volume(cells, level.dimension(), new BlockPos(24, 80, 0));
        require(house.volume().faceCount() == 10, "shared volume face");
        require(house.toTarget(Vec3.atCenterOf(entry.origin())).equals(Vec3.atCenterOf(house.targetOrigin())),
            "mapped volume position");
        var inherited = portals.renderStyle(exit);
        require(inherited.inherited(), "new endpoint inherits style");
        var display = PortalRenderStyle.pixelGrid(48, 64).withCadence(new PortalRenderStyle.MaxFps(30))
            .withImageEffects(art.arcane.portalforge.api.PortalImageEffects.CLEAR.withWarp(0, 12, 2));
        var changed = portals.setRenderStyle(exit, display);
        require(changed.equals(portals.setRenderStyle(exit, display)), "equal writes preserve revision");
        require(portals.renderStyle(pair.first().id()).inherited(), "styles independent between paired ends");
        var now = portals.gameTime();
        var ramp = new PortalInstability(ResourceLocation.tryParse("optics_portals_authoring_qa:power"), 0, 1, now, 80);
        var driven = portals.setInstability(exit, ramp);
        require(driven.baseRevision() == changed.baseRevision() && driven.instability().orElseThrow().at(now + 40) == 0.5f,
            "independent signal revision and interpolation");
        portals.setDefaultRenderStyle(PortalRenderStyle.CLEAR);
        require(portals.renderStyle(house.id()).inherited() && portals.renderStyle(house.id()).style().equals(PortalRenderStyle.CLEAR),
            "volume inherits server default");
        require(portals.renderStyle(exit).style().equals(display), "overridden endpoint keeps its style");
        require(portals.resetRenderStyle(exit).style().equals(PortalRenderStyle.CLEAR), "reset to live default");
        require(portals.renderStyle(exit).instability().isPresent(), "base reset preserves signal");
        portals.setDefaultRenderStyle(PortalRenderStyle.ADAPTIVE);
        require(portals.remove(exit) && portals.find(pair.first().id()).isEmpty(), "remove both endpoints");
        require(portals.remove(mirror.first().id()) && portals.remove(house.id()), "remove mirror and volume");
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
