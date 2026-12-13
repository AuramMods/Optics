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
        if (scene.equals("disable") || scene.equals("tilt")) {
            var p=api.authored().stream().filter(o -> o.name().equals("Fixture entrance")).findFirst().orElseThrow();
            if (scene.equals("disable")) api.editAuthored(p.id(),p.revision(),p.name(),false,p.edge());
            else api.placeAuthored(p.id(),WorkshopPose.of(p.pose().dimension(),p.pose().center(),new org.joml.Quaterniond().rotationYXZ(0.3,0.09,0.03)));
            return;
        }
        if (scene.equals("clearRemoteScreen")) {
            var screen = api.authored().stream().filter(p -> p.name().equals("Fixture remote screen")).findFirst().orElseThrow();
            api.remove(screen.id());
            return;
        }
        if (scene.equals("unlink") || scene.equals("relink")) {
            var entrance = api.authored().stream().filter(p -> p.name().equals("Fixture entrance")).findFirst().orElseThrow();
            var exit = api.authored().stream().filter(p -> p.name().equals("Fixture exit")).findFirst().orElseThrow();
            api.linkAuthored(entrance.id(), entrance.revision(), scene.equals("unlink") ? null : exit.id(), exit.revision());
            return;
        }
        for (var p : api.authored()) if (p.name().startsWith("Fixture ")) api.remove(p.id());
        if (scene.equals("clear")) return;
        if (scene.equals("shimmerPair")) {
            var source = PortalVolume.box(Level.OVERWORLD, new BlockPos(14,101,17), new BlockPos(18,104,17));
            var exit = PortalVolume.box(Level.OVERWORLD, new BlockPos(46,101,17), new BlockPos(50,104,17));
            pair(api, new PortalBlueprint(source, PortalBlueprint.Shape.CUBIC, Direction.SOUTH),
                new PortalBlueprint(exit, PortalBlueprint.Shape.CUBIC, Direction.NORTH));
            var screen = PortalVolume.box(Level.OVERWORLD, new BlockPos(48,102,21), new BlockPos(49,103,21));
            api.createAuthored("Fixture remote screen", AuthoredPortal.Kind.VIEWER,
                new PortalBlueprint(screen, PortalBlueprint.Shape.CUBIC, Direction.SOUTH), false, PortalEdge.PLAIN);
            return;
        }
        if (scene.equals("mixed")) {
            var a = PortalVolume.box(Level.OVERWORLD,new BlockPos(12,101,16),new BlockPos(20,106,18));
            var b = PortalVolume.box(Level.NETHER,new BlockPos(12,101,16),new BlockPos(20,106,18));
            pair(api,new PortalBlueprint(a,PortalBlueprint.Shape.CUBIC,Direction.SOUTH),
                new PortalBlueprint(b,PortalBlueprint.Shape.CUBIC,Direction.SOUTH));
            for (int z : new int[]{5,30}) {
                var mirror = PortalVolume.box(Level.NETHER,new BlockPos(12,101,z),new BlockPos(20,106,z+1));
                api.createAuthored("Fixture mirror "+z,AuthoredPortal.Kind.MIRROR,
                    new PortalBlueprint(mirror,PortalBlueprint.Shape.CUBIC,Direction.SOUTH),false,PortalEdge.PLAIN);
            }
            return;
        }
        if (scene.equals("bearing") || scene.equals("ridge") || scene.equals("ridgeViewer")) {
            boolean lod = !scene.equals("bearing");
            var dimension = lod ? Level.NETHER : Level.OVERWORLD;
            var origin = lod ? new BlockPos(-3,81,0) : new BlockPos(5,81,8);
            var target = lod ? new BlockPos(157,81,0) : new BlockPos(221,81,8);
            var a = new PortalBlueprint(PortalVolume.box(dimension,origin,origin.offset(6,5,0)),PortalBlueprint.Shape.CUBIC,Direction.SOUTH);
            var b = new PortalBlueprint(PortalVolume.box(Level.OVERWORLD,target,target.offset(6,5,0)),PortalBlueprint.Shape.CUBIC,Direction.NORTH);
            if (scene.equals("ridgeViewer")) {
                var viewer = api.createAuthored("Fixture ridge camera",AuthoredPortal.Kind.VIEWER,a,false,PortalEdge.PLAIN);
                api.aimCamera(viewer.id(),new AuthoredPortal.Camera(Level.OVERWORLD,new BlockPos(160,83,-4),0,0));
            } else pair(api,a,b);
            return;
        }
        boolean bent = scene.endsWith("_BENT");
        String name = bent ? scene.substring(0,scene.length()-5) : scene;
        int split = name.lastIndexOf('_');
        var shape = PortalBlueprint.Shape.valueOf(name.substring(0,split));
        var kind = AuthoredPortal.Kind.valueOf(name.substring(split+1));
        var start = new BlockPos(14,101,16);
        var cells = new ArrayList<BlockPos>();
        for (int x=0; x<5; x++) for (int y=0; y<4; y++) for (int z=0; z<3; z++) {
            if (bent && (y > x || y < x-1 || z > 1)) continue;
            if (!bent && shape.usesMarkerVolume() && x==2) continue;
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
