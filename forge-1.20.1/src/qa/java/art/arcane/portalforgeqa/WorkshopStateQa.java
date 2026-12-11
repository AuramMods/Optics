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
        api.aimCamera(c.id(),new AuthoredPortal.Camera(net.minecraft.world.level.Level.NETHER,p,45,19));
        api.placeAuthored(a.id(),WorkshopPose.of(net.minecraft.world.level.Level.NETHER,
            new net.minecraft.world.phys.Vec3(20.25,125.5,13.75),new org.joml.Quaterniond().rotationYXZ(0.4,0.2,-0.3)));
        api.setRenderStyle(a.id(),PortalRenderStyle.ADAPTIVE.withQualityCurve(PortalQualityCurve.DEFAULT
            .withGrazing(new PortalQualityCurve.Grazing(20,75,0.5f,0.25f))));
        System.out.println("OPTICS_WORKSHOP_QA state passed");
    }
    private static void check(boolean ok,String name) {
        if (!ok) throw new AssertionError(name);
    }
}
