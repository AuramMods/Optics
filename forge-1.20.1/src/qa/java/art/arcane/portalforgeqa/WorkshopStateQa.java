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
        System.out.println("OPTICS_WORKSHOP_QA state passed");
    }
    private static void check(boolean ok,String name) {
        if (!ok) throw new AssertionError(name);
    }
}
