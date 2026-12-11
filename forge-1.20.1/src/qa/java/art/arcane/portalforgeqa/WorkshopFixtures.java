package art.arcane.portalforgeqa;

import art.arcane.portalforge.api.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;

/** Places reproducible authored geometry via the API in the disposable visual replay. */
final class WorkshopFixtures {
    static void set(MinecraftServer server,String scene) {
        var api = OpticsPortalsApi.portals(server);
        for (var p : api.authored()) if (p.name().startsWith("Fixture ")) api.remove(p.id());
        if (scene.equals("clear")) return;
        if (scene.equals("bearing") || scene.equals("ridge")) {
            boolean lod = scene.equals("ridge");
            var dimension = lod ? Level.NETHER : Level.OVERWORLD;
            var origin = lod ? new BlockPos(-3,81,0) : new BlockPos(5,81,8);
            var target = lod ? new BlockPos(157,81,0) : new BlockPos(221,81,8);
            var a = new PortalBlueprint(PortalVolume.box(dimension,origin,origin.offset(6,5,0)),PortalBlueprint.Shape.CUBIC,Direction.SOUTH);
            var b = new PortalBlueprint(PortalVolume.box(Level.OVERWORLD,target,target.offset(6,5,0)),PortalBlueprint.Shape.CUBIC,Direction.NORTH);
            pair(api,a,b);
            return;
        }
        var parts = scene.split("_");
        var shape = PortalBlueprint.Shape.valueOf(parts[0]);
        var kind = AuthoredPortal.Kind.valueOf(parts[1]);
        var start = new BlockPos(14,101,16);
        var cells = new ArrayList<BlockPos>();
        for (int x=0; x<5; x++) for (int y=0; y<4; y++) for (int z=0; z<3; z++) {
            if (shape == PortalBlueprint.Shape.VOLUMETRIC && x==2) continue;
            if (shape == PortalBlueprint.Shape.PARABOLIC && x>0 && y>0 && x+y>=5) continue;
            cells.add(start.offset(x,y,z));
        }
        var a = new PortalBlueprint(PortalVolume.of(Level.OVERWORLD,cells),shape,Direction.SOUTH);
        if (kind == AuthoredPortal.Kind.PORTAL) {
            var target = new BlockPos(46,101,16);
            pair(api,a,new PortalBlueprint(PortalVolume.box(Level.OVERWORLD,target,target.offset(4,3,2)),PortalBlueprint.Shape.CUBIC,Direction.SOUTH));
        } else {
            var p = api.createAuthored("Fixture "+scene,kind,a,false,PortalEdge.WISPY);
            if (kind == AuthoredPortal.Kind.VIEWER) {
                var pos = new BlockPos(48,103,18);
                var cameraBlock = net.minecraftforge.registries.ForgeRegistries.BLOCKS.getValue(new net.minecraft.resources.ResourceLocation("optics_portals:portal_camera"));
                server.overworld().setBlockAndUpdate(pos,cameraBlock.defaultBlockState());
                api.aimCamera(p.id(), new AuthoredPortal.Camera(Level.OVERWORLD,pos,180,0));
            }
        }
        System.out.println("OPTICS_QA_FIXTURE " + scene + " objects=" + api.authored().size());
    }

    private static void pair(PortalService api,PortalBlueprint a,PortalBlueprint b) {
        var source = api.createAuthored("Fixture entrance",AuthoredPortal.Kind.PORTAL,a,true,PortalEdge.PLAIN);
        var exit = api.createAuthored("Fixture exit",AuthoredPortal.Kind.PORTAL,b,true,PortalEdge.PLAIN);
        api.linkAuthored(source.id(),source.revision(),exit.id(),exit.revision());
    }
}
