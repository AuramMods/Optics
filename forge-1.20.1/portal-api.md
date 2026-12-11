# Portals from another Forge mod

Use Optics Portals 0.1.2 or later on the client and server. In a ForgeGradle development project, put the release jar in `libs/` and let ForgeGradle remap it into your workspace.

```groovy
repositories { flatDir { dirs 'libs' } }
dependencies { implementation fg.deobf('local:OpticsPortals:0.1.2') }
```

Declare `optics_portals` as a dependency in your mod's `mods.toml`. Import the types from `art.arcane.portalforge.api`. Get the service on the logical server thread. A server tick handler, command, or queued server task can use it. Keep the returned endpoint or volume UUID in your own saved data if you need to find it again. The returned records describe the portal at the time of the call. Optics saves the portal itself and publishes changes to clients.

## Move the view through a linked pair

This example uses Minecraft's `ServerLevel`, `Level`, `BlockPos`, `Direction`, and the Optics API. The exit rises 3.5 blocks while it turns. A player looking into the stationary entrance sees that movement from their own viewpoint.

```java
PortalService portals = OpticsPortalsApi.portals(level.getServer());
var entrance = new PortalOpening(level.dimension(), new BlockPos(0, 80, 0), Direction.SOUTH, 3, 4);
var exit = new PortalOpening(Level.OVERWORLD, new BlockPos(24, 80, 0), Direction.NORTH, 3, 4);
var pair = portals.link(entrance, exit, PortalShape.ellipse(1, 0.75), PortalEdge.PLAIN);
var end = pair.second().id();
var raised = PortalPlacement.offset(0, 3.5, 0).withRotation(45, 19, 0);
portals.animate(end, raised, 100, PortalEasing.SINE, PortalRepeat.PING_PONG);
```

Offsets are absolute relative to the anchor in world-axis blocks, up to 16 on each axis. Roll, pitch and yaw turn around the opening's center, in that order, in degrees. Angles interpolate through the values you supply, so a turn from 0 to 360 makes a full revolution. Duration is in game ticks. Send one animation when it starts. Both the server and the renderer sample it against game time. Use `place(end, PortalPlacement.IDENTITY)` to restore the original pose, or `move(end, newOpening)` to change the anchor or dimension. Player crossings use the live pose and the destination collision check.

For an in-game test, create the pair, then run the second command to animate its exit regardless of which opening you are aiming at.

```mcfunction
/optics create 0 80 0 south 24 80 0 north 3 4
/execute positioned 24 80 0 run optics animate nearest 0 3.5 0 45 19 0 100 sine ping_pong
/execute positioned 24 80 0 run optics rest nearest
```

## Mirrors and flat shapes

```java
var mirror = portals.mirror(entrance, PortalShape.circle(), PortalEdge.PLAIN);
portals.place(mirror.first().id(), PortalPlacement.rotation(45, 19, 0));
portals.setShape(end, PortalShape.ellipse(1, 0.55).sheared(0.3));
```

Use a fresh opening for the mirror. It reflects the viewer across its plane and has one endpoint. An ordinary linked pair shares its outline at both ends. Shape operations use coordinates in the opening's plane. You can also pass command grammar such as `PortalShape.parse("ring(1,0.53)")`. To try a flat wall mirror, run `/optics mirror 8 80 0 south 3 4` in front of a backing wall.

## Make a building show another place

Build the shell and leave a doorway if players should walk inside. Capture the inclusive corners of the building, then choose the minimum corner of the corresponding destination box.

```java
var shell = PortalVolume.capture(level, new BlockPos(0, 80, 0), new BlockPos(6, 84, 6));
var house = portals.volume(shell, Level.NETHER, new BlockPos(40, 70, 40),
    net.minecraft.world.level.block.Rotation.NONE, true);
```

The GPU draws the exposed block faces and records the nearest visible face at each covered pixel. From outside, the side wall and front wall can cut the destination at different depths. Inside the source box the virtual eye moves as if you were standing at the corresponding destination position. A ray through an empty doorway can still see the local world. The volume changes the view only. Source blocks retain their ordinary collisions, and walking through a wall or doorway never teleports the player.

```mcfunction
/optics volume create 0 80 0 6 84 6 minecraft:the_nether 40 70 40 none live
/optics volume inspect nearest
/optics volume retarget nearest minecraft:overworld 24 80 0 clockwise_90
/optics volume remove nearest
```

The default `blocks` mode captures non-air cells once. `live` captures the loaded box once a second. For a specific material, use the predicate overload of `capture`, keep live mode off, and call `reshape` when your mod changes the structure. `PortalVolume.of` takes an explicit collection of world block positions. `PortalVolume.box` fills the box, including air. Each cell covers one whole block, including when its source block is a slab or stair. A volume can span up to 32 cells on each axis and have up to 16,384 exposed faces. Volume destinations support quarter turns about the vertical axis. The renderer draws volumes as root views. Nested views are supported between planar endpoints.

## Observe changes and remove portals

Subscribe to `PortalEvent.Created`, `Changed`, or `Removed` on `MinecraftForge.EVENT_BUS` for changes made through the API, commands, or wand. Volumes post the corresponding `PortalVolumeEvent` events. `PortalTraverseEvent` is cancellable and includes the player, destination and proposed arrival. Call `portals.remove(id)` with either endpoint or the volume ID to remove the entire portal. Use `find(id)` for a pair or mirror and `findVolume(id)` for a building.
