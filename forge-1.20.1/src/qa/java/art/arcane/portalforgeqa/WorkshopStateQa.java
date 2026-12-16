package art.arcane.portalforgeqa;

import art.arcane.portalforge.api.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import java.util.UUID;

final class WorkshopStateQa {
    static void exercise(MinecraftServer server, boolean restarted) {
        var api = OpticsPortalsApi.portals(server);
        if (restarted) {
            var objects = api.authored();
            var a = objects.stream().filter(p -> p.name().equals("Atrium")).findFirst().orElseThrow();
            var b = api.findAuthored(a.peer()).orElseThrow();
            var c = objects.stream().filter(p -> p.kind() == AuthoredPortal.Kind.VIEWER).findFirst().orElseThrow();
            check(a.id().equals(b.peer()) && !a.traversal() && b.traversal() && !a.blueprint().planar(), "saved bidirectional link");
            check(a.blueprint().front() == Direction.WEST && b.blueprint().front() == Direction.NORTH, "saved flipped front");
            check(api.flipAuthored(a.id(), a.revision()).blueprint().front() == Direction.EAST, "restore linked front after restart");
            check(c.camera().dimension().equals(net.minecraft.world.level.Level.NETHER) && c.camera().pitch() == 19, "saved viewer camera");
            check(a.pose().dimension().equals(net.minecraft.world.level.Level.NETHER)
                && a.pose().center().equals(new net.minecraft.world.phys.Vec3(20.25,125.5,13.75)), "moved portal pose after restart");
            var incidence = api.renderStyle(a.id()).style().qualityCurve().grazing();
            check(incidence.equals(new PortalQualityCurve.Grazing(20,75,0.5f,0.25f)) && incidence.weight(75)==1
                && incidence.weight(20)==0, "authored angle curve after restart");
            api.remove(a.id());
            check(api.findAuthored(b.id()).orElseThrow().peer() == null, "delete disconnects partner");
            System.out.println("OPTICS_WORKSHOP_QA persistence passed");
            return;
        }
        var p = new BlockPos(4,140,4);
        var source = new PortalBlueprint(PortalVolume.box(server.overworld().dimension(),p,p.offset(2,3,1)),PortalBlueprint.Shape.PARABOLIC, Direction.EAST);
        var exit = new PortalBlueprint(PortalVolume.box(net.minecraft.world.level.Level.NETHER,p,p.offset(3,3,0)),PortalBlueprint.Shape.CUBIC,Direction.NORTH);
        var a = api.createAuthored("Atrium",AuthoredPortal.Kind.PORTAL,source,false,PortalEdge.PLAIN);
        var b = api.createAuthored("Hearth",AuthoredPortal.Kind.PORTAL,exit,true,PortalEdge.WISPY);
        var c = api.createAuthored("Periscope",AuthoredPortal.Kind.VIEWER,source,false,PortalEdge.PLAIN);
        api.linkAuthored(a.id(),a.revision(),b.id(),b.revision());
        var d = api.createAuthored("Third",AuthoredPortal.Kind.PORTAL,exit,true,PortalEdge.WISPY);
        boolean rejected = false;
        try { api.linkAuthored(a.id(),a.revision(),d.id(),d.revision()); }
        catch (IllegalArgumentException expected) { rejected = true; }
        check(rejected && api.findAuthored(d.id()).orElseThrow().peer()==null, "stale relink is atomic");
        api.remove(d.id());
        var linked = api.findAuthored(a.id()).orElseThrow();
        var partner = api.findAuthored(b.id()).orElseThrow();
        var flipped = api.flipAuthored(linked.id(), linked.revision());
        check(flipped.blueprint().front() == Direction.WEST && flipped.peer().equals(partner.id())
            && api.findAuthored(b.id()).orElseThrow().equals(partner), "flip keeps partner intact");
        rejected = false;
        try { api.flipAuthored(linked.id(), linked.revision()); }
        catch (IllegalArgumentException expected) { rejected = true; }
        check(rejected && api.findAuthored(a.id()).orElseThrow().equals(flipped), "stale flip leaves facing intact");
        api.aimCamera(c.id(),new AuthoredPortal.Camera(net.minecraft.world.level.Level.NETHER,p,45,19));
        api.placeAuthored(a.id(),WorkshopPose.of(net.minecraft.world.level.Level.NETHER,
            new net.minecraft.world.phys.Vec3(20.25,125.5,13.75),new org.joml.Quaterniond().rotationYXZ(0.4,0.2,-0.3)));
        api.setRenderStyle(a.id(),PortalRenderStyle.ADAPTIVE.withQualityCurve(PortalQualityCurve.DEFAULT
            .withGrazing(new PortalQualityCurve.Grazing(20,75,0.5f,0.25f))));
        System.out.println("OPTICS_WORKSHOP_QA state passed");
    }
    static void cameraBlocks(net.minecraft.server.level.ServerPlayer first, net.minecraft.server.level.ServerPlayer second) {
        var api = OpticsPortalsApi.portals(first.server);
        var home = first.serverLevel();
        var away = second.serverLevel();
        var pos = new BlockPos(8,125,8);
        var block = net.minecraftforge.registries.ForgeRegistries.BLOCKS.getValue(new net.minecraft.resources.ResourceLocation("optics_portals:portal_camera"));
        var shape = new PortalBlueprint(PortalVolume.box(home.dimension(),pos,pos.above()),PortalBlueprint.Shape.CUBIC,Direction.SOUTH);
        var viewer = api.createAuthored("Spare camera",AuthoredPortal.Kind.VIEWER,shape,false,PortalEdge.PLAIN);
        var item = new net.minecraft.world.item.ItemStack(block);
        item.getOrCreateTag().putUUID("OpticsViewer",viewer.id());
        home.setBlockAndUpdate(pos,block.defaultBlockState());
        block.setPlacedBy(home,pos,home.getBlockState(pos),first,item);
        check(api.findAuthored(viewer.id()).orElseThrow().camera().dimension()==home.dimension(),"camera first placement");
        away.setBlockAndUpdate(pos,block.defaultBlockState());
        second.setXRot(19);
        block.setPlacedBy(away,pos,away.getBlockState(pos),second,item.copy());
        home.removeBlock(pos,false);
        var active=api.findAuthored(viewer.id()).orElseThrow().camera();
        check(active.dimension()==away.dimension() && active.pitch()==19,"duplicate replacement survives old housing removal");
        block.playerWillDestroy(away,pos,away.getBlockState(pos),second);
        away.removeBlock(pos,false);
        check(api.findAuthored(viewer.id()).orElseThrow().camera()==null && second.getInventory().contains(item),"recover bound camera");
        api.remove(viewer.id());
        home.setBlockAndUpdate(pos,block.defaultBlockState());
        block.setPlacedBy(home,pos,home.getBlockState(pos),first,item);
        check(api.findAuthored(viewer.id()).isEmpty(),"orphan camera stays inert");
        home.removeBlock(pos,false);
        System.out.println("OPTICS_WORKSHOP_CAMERA replacement, mining and orphan passed");
    }

    private static void check(boolean ok,String name) {
        if (!ok) throw new AssertionError(name);
    }
}
