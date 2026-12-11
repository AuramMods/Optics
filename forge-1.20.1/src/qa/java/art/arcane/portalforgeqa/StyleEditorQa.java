package art.arcane.portalforgeqa;

import art.arcane.portalforge.BlissPortalLighting;
import art.arcane.portalforge.api.OpticsPortalsApi;
import art.arcane.portalforge.api.PortalInstability;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.commands.Commands;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.system.MemoryStack;

import static org.lwjgl.opengl.GL45C.*;

/** Drive native widgets inside the hidden fixture without sending operating-system input. */
@Mod.EventBusSubscriber(modid = "optics_portals_authoring_qa", value = Dist.CLIENT)
public final class StyleEditorQa {
    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var root = Commands.literal("optics_editor_qa").requires(source -> source.hasPermission(2));
        root.then(Commands.literal("sampleHistory").executes(ctx -> {
            Minecraft.getInstance().execute(StyleEditorQa::sampleHistory);
            return 1;
        }));
        for (String action : new String[]{"press", "tint", "name", "wisp", "speed"}) {
            root.then(Commands.literal(action).then(Commands.argument("value", StringArgumentType.greedyString()).executes(ctx -> {
                String value = StringArgumentType.getString(ctx, "value");
                Minecraft.getInstance().execute(() -> interact(action, value));
                return 1;
            })));
        }
        root.then(Commands.literal("perspective").then(Commands.argument("mode",StringArgumentType.word()).executes(ctx -> {
            String mode = StringArgumentType.getString(ctx,"mode");
            Minecraft.getInstance().execute(() -> {
                try {
                    var perspective = Class.forName("com.github.exopandora.shouldersurfing.api.client.Perspective");
                    var api = Class.forName("com.github.exopandora.shouldersurfing.api.client.IShoulderSurfing");
                    var controller = api.getMethod("getInstance").invoke(null);
                    api.getMethod("changePerspective",perspective).invoke(controller,perspective.getField(mode).get(null));
                    System.out.println("OPTICS_QA_PERSPECTIVE " + perspective.getMethod("current").invoke(null));
                } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            });
            return 1;
        })));
        root.then(Commands.literal("input").then(Commands.argument("key",StringArgumentType.word()).executes(ctx -> {
            var key=StringArgumentType.getString(ctx,"key");
            var game=Minecraft.getInstance();
            game.execute(() -> {
                boolean handled;
                if (key.equals("wheel"))
                    handled=net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new net.minecraftforge.client.event.InputEvent.MouseScrollingEvent(1,false,false,false,0,0));
                else handled=net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new net.minecraftforge.client.event.InputEvent.InteractionKeyMappingTriggered(
                    key.equals("left") ? 0 : 1,key.equals("left") ? game.options.keyAttack : game.options.keyUse,net.minecraft.world.InteractionHand.MAIN_HAND));
                System.out.println("OPTICS_WORKSHOP_INPUT "+key+" consumed="+handled);
            });
            return 1;
        })));
        for (String key : new String[]{"walk", "sneak"}) root.then(Commands.literal(key).then(Commands.argument("down",com.mojang.brigadier.arguments.BoolArgumentType.bool()).executes(ctx -> {
            boolean down=com.mojang.brigadier.arguments.BoolArgumentType.getBool(ctx,"down");
            var game=Minecraft.getInstance();
            game.execute(() -> (key.equals("walk") ? game.options.keyUp : game.options.keyShift).setDown(down));
            return 1;
        })));
        root.then(Commands.literal("wand").executes(ctx -> {
            var mc = Minecraft.getInstance();
            mc.execute(() -> {
                var p = mc.player;
                var hand = net.minecraft.world.InteractionHand.MAIN_HAND;
                var hit = p.pick(p.getBlockReach(), 1, false);
                if (hit instanceof net.minecraft.world.phys.BlockHitResult block && hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK)
                    mc.gameMode.useItemOn(p,hand,block);
                else mc.gameMode.useItem(p,hand);
            });
            return 1;
        }));
        root.then(Commands.literal("observer").then(Commands.argument("phase",StringArgumentType.word()).executes(ctx -> {
            WorkshopObserver.run(ctx.getSource().getLevel().players().get(0),StringArgumentType.getString(ctx,"phase"));
            return 1;
        })));
        root.then(Commands.literal("fixture").then(Commands.argument("name",StringArgumentType.word()).executes(ctx -> {
            WorkshopFixtures.set(ctx.getSource().getServer(),StringArgumentType.getString(ctx,"name"));
            return 1;
        })));
        root.then(Commands.literal("cameraItem").executes(ctx -> {
            var player = ctx.getSource().getLevel().players().stream().findFirst().orElseThrow();
            var inv = player.getInventory();
            for (int i=0; i<36; i++) {
                var stack = inv.getItem(i);
                if (stack.getTag()==null || !stack.getTag().hasUUID("OpticsViewer")) continue;
                var wand = inv.getItem(inv.selected);
                inv.setItem(inv.selected,stack); inv.setItem(i,wand);
                player.inventoryMenu.broadcastChanges();
                System.out.println("OPTICS_CAMERA_SELECTED " + stack.getTag().getUUID("OpticsViewer"));
                return 1;
            }
            throw new IllegalStateException("Bound camera missing");
        }));
        for (String action : new String[]{"useBlock","mineBlock"}) {
            root.then(Commands.literal(action).then(Commands.argument("pos",net.minecraft.commands.arguments.coordinates.BlockPosArgument.blockPos()).executes(ctx -> {
                var pos=net.minecraft.commands.arguments.coordinates.BlockPosArgument.getLoadedBlockPos(ctx,"pos");
                var game=Minecraft.getInstance();
                game.execute(() -> {
                    var face = net.minecraft.core.Direction.UP;
                    if (action.equals("useBlock")) {
                        var hit = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(pos).add(0,0.5,0),face,pos,false);
                        game.gameMode.useItemOn(game.player,net.minecraft.world.InteractionHand.MAIN_HAND,hit);
                    } else game.gameMode.startDestroyBlock(pos,face);
                });
                return 1;
            })));
        }
        root.then(Commands.literal("objects").executes(ctx -> {
            var portals = OpticsPortalsApi.portals(ctx.getSource().getServer());
            for (var p : portals.authored()) System.out.println("OPTICS_WORKSHOP_QA " + p.name() + " " + p.kind()
                + " " + p.blueprint().shape() + " markers=" + p.blueprint().markers().cellCount() + " peer=" + p.peer()
                + " dimension=" + p.pose().dimension().location() + " center=" + p.pose().center()
                + " rotation=" + p.pose().rotation() + " camera=" + p.camera());
            return 1;
        }));
        root.then(Commands.literal("grant").executes(ctx -> {
            var server = ctx.getSource().getServer();
            var players = server.getPlayerList();
            var player = players.getPlayerByName("AuramShaderLab");
            if (player == null || !server.isSingleplayer()) throw new IllegalStateException("Missing replay player");
            players.op(player.getGameProfile());
            if (!player.hasPermissions(2)) throw new IllegalStateException("Replay player did not receive operator permission");
            return 1;
        }));
        root.then(Commands.literal("power").executes(ctx -> {
            var portals = OpticsPortalsApi.portals(ctx.getSource().getServer());
            var ramp = new PortalInstability(ResourceLocation.tryParse("optics_portals_authoring_qa:power"),
                0, 1, portals.gameTime(), 80);
            for (var pair : portals.near(ctx.getSource().getLevel().dimension(), ctx.getSource().getPosition(), 12))
                portals.setInstability(pair.first().id(), ramp);
            return 1;
        }));
        event.getDispatcher().register(root);
    }

    /** Read the shader's history settings for the single root in mirror-quality.txt. */
    private static void sampleHistory() {
        int table = BlissPortalLighting.contextTexture();
        if (table == 0) throw new IllegalStateException("No published portal context");
        int previousPackBuffer = glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING);
        try (var stack = MemoryStack.stackPush()) {
            glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
            var data = stack.mallocFloat(4);
            glGetTextureSubImage(table, 0, 50, 1, 0, 1, 1, 1,
                GL_RGBA, GL_FLOAT, data);
            System.out.println("OPTICS_QA_HISTORY fade=" + data.get(0) + " interval=" + data.get(3)
                + " previous=" + BlissPortalLighting.previousCaptureColor());
        } finally {
            glBindBuffer(GL_PIXEL_PACK_BUFFER, previousPackBuffer);
        }
    }

    private static void interact(String action, String value) {
        var screen = Minecraft.getInstance().screen;
        if (screen == null)
            throw new IllegalStateException("Expected the portal style editor");
        String label = action.equals("tint") ? "Tint RGB" : action.equals("name") ? "Name"
            : action.equals("wisp") ? "Wisp width" : action.equals("speed") ? "Wisp speed" : value;
        for (var child : screen.children()) {
            if (!(child instanceof AbstractWidget widget) || !widget.active || !widget.getMessage().getString().equals(label)) continue;
            if (widget instanceof EditBox box && !action.equals("press")) box.setValue(value);
            else if (widget instanceof Button button && action.equals("press")) button.onPress();
            else continue;
            System.out.println("OPTICS_EDITOR_QA " + action + " " + value);
            return;
        }
        throw new IllegalStateException("No active portal style editor widget " + label);
    }
}
