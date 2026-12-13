# Portals from another Forge mod

The [creative workshop guide](workshop.md) covers named openings, fitted geometry, cameras and carrying from the public service.

Use Optics Portals 0.1.4 or later on the client and server. In a ForgeGradle development project, put the release jar in `libs/` and let ForgeGradle remap it into your workspace.

```groovy
repositories { flatDir { dirs 'libs' } }
dependencies { implementation fg.deobf('local:OpticsPortals:0.1.4') }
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

## Style an entrance

The style belongs to the UUID of the source you look through. Use the volume ID for a building. The opposite end of a pair can inherit the server default while the entrance uses an override. The style methods below require the adaptive-rendering build of Optics Portals.

```java
var style = portals.renderStyle(entranceId).style();
portals.setRenderStyle(entranceId, style.withGrade(new PortalRenderStyle.Grade(0xcdedff, 0.15f, -0.25f)));
var display = PortalRenderStyle.pixelGrid(48, 64).withCadence(new PortalRenderStyle.MaxFps(30));
portals.setRenderStyle(mirror.first().id(), display);
```

The tint is a 24-bit sRGB color. Exposure is in stops. Bliss combines these in linear color before applying fog in the observer's world. Call `setPairRenderStyle` to style both directions or `resetRenderStyle` to resume inheritance. `setDefaultRenderStyle` affects inherited styles across the save. An equal update preserves the revision.

Operators can inspect or edit the nearest entrance, an endpoint or volume UUID, or the server default. The editor previews changes in the running scene. Apply submits the edited base revision. If a second operator changes it in the meantime, Reload server values opens the new revision.

```mcfunction
/optics style edit nearest
/optics style edit defaults
/optics style nearest
/optics style nearest tint cdedff
/optics style nearest preset pixel_mirror
/optics style nearest fps 30
/optics style nearest reset
```

### Drive instability from a machine

Send one ramp when the machine changes power state. The client evaluates the ramp between ticks. An operator can edit the base style while the ramp runs.

```java
var current = portals.renderStyle(entranceId);
long now = portals.gameTime();
float start = current.instability().map(signal -> signal.at(now)).orElse(0f);
portals.setInstability(entranceId, new PortalInstability(
    new ResourceLocation("examplemod", "reactor"), start, powered ? 0f : 1f, now, 40));
```

Call `clearInstability` when the controller detaches. Subscribe to `PortalStyleEvent` on the Forge bus for base and signal changes. An empty event target identifies the server default.

### Cut a pattern into a planar opening

An outline grid controls the steps along a circle, ring, or animated edge. A mask can cut additional holes within it. Both are independent of the projection's image grid and the server's traversal shape.

```mcfunction
/optics shape nearest circle
/optics style nearest outline steps 8 8
/optics style nearest mask texture optics_portals:diamond_ore
/optics style nearest mask bits 4 4 90606090
/optics style nearest mask none
/optics style nearest outline smooth
```

A mask named `examplemod:flecks` loads from `assets/examplemod/textures/portal_masks/flecks.png`. Alpha values from 128 to 255 reveal the destination. A missing or loading mask reveals the source scene. A bit grid reads rows from top to bottom and the high bit first, padding each row to a byte. For Java callers use `style.withOutline(style.outline().withMask(new PortalOutline.Texture(id)))` or `new PortalOutline.Bits(width, height, hex)`.

### Tune image softness and refresh by screen coverage

The small, medium and large curve points use fractions of the original viewport. The operator editor displays those fractions as percentages. Set each point's linear density, refresh ratio and blur in internal pixels. For example, the following uses 60% density and half-rate refresh when the opening covers 1% of the screen.

```mcfunction
/optics style nearest curve medium 0.01 0.6 0.5 1
/optics style nearest grazing 45 80 3
/optics style nearest haze bbccee 0.12
/optics style nearest warp 0 12 0.75
```

The grazing effect ramps from zero at 45° off the surface normal to three pixels of blur at 80°. Haze mixes a color into the destination before parent fog. The warp example leaves a stable portal clear and gives a fully unstable portal up to 12 pixels of distortion at 0.75 Hz. An operator can preview these controls under **Image → Edit coverage curve** and **Effects** in `/optics style edit nearest`.

```java
var base = portals.renderStyle(entranceId).style();
var curve = base.qualityCurve().withPoint(PortalQualityCurve.Size.MEDIUM,
    new PortalQualityCurve.Point(0.01f, 0.6f, 0.5f, 1f));
var effects = base.imageEffects().withGrazing(45, 80, 3)
    .withHaze(0xbbccee, 0.12f).withWarp(0, 12, 0.75f);
portals.setRenderStyle(entranceId, base.withQualityCurve(curve).withImageEffects(effects));
```

### Put a remote view or a mirror into ore flecks

The following creates a view from the south face of a diamond ore block at (0, 80, 0) to an opening 24 blocks east. The ore remains a normal solid, mineable block. The far endpoint acts as the camera for this view.

```mcfunction
/setblock 0 80 0 minecraft:diamond_ore
/optics create 0 80 1 south 24 80 0 north 1 1
/execute positioned 0 80 1 run optics edge nearest plain
/execute positioned 0 80 1 run optics attach nearest 0 80 0 south
/execute positioned 0 80 0 run optics style nearest mask sprites optics_portals:ores
```

For a micro-mirror, start with `/optics mirror 0 80 1 south 1 1` and run the attachment and mask commands. All six host faces work with an opaque baked model face on the block boundary. In the operator editor, aim at that block, open `/optics style edit <endpoint UUID>`, select **Outline → Attach to targeted block face**, then **Apply**. A newly attached face needs a mask. The editor selects the ore sprite masks when the draft has none. Moving the source endpoint with the normal move API detaches it.

```java
portals.attachFace(id, level.dimension(), pos, Direction.UP);
var style = portals.renderStyle(id).style();
var masks = new PortalOutline.SpriteMasks(ResourceLocation.tryParse("optics_portals:ores"));
portals.setRenderStyle(id, style.withOutline(style.outline().withMask(masks)));
```

Each face uses the positions and UVs of the quads selected by its block model at that position. For `mask sprites examplemod:flecks`, a quad displaying `minecraft:block/diamond_ore` reads `assets/examplemod/textures/portal_masks/flecks/minecraft/block/diamond_ore.png`. A different sprite selects its own companion. Missing companions leave the host visible. Use a fixed texture or bit grid when every variant should use the same pattern. Clients that lack the host-view channel receive neither a face-bound opening nor its return view.

### Add a reflective surface

```mcfunction
/optics style nearest preset frosted
/optics style nearest coating 0.6 0.3 0.8 708399 normal
/optics style nearest coating off
```

After strength, supply roughness, Fresnel strength, an sRGB miss color and one of `normal`, `add`, `multiply`, or `screen`. Fresnel strength 0 gives a constant weight, while 1 concentrates the reflection at grazing angles. Roughness widens the sampling footprint at a hit and rejects neighbors at different depths. The trace uses visible opaque pixels belonging to the immediate parent view. A ray that leaves the screen, encounters unavailable depth, or finds no matching surface returns the miss color. A true mirror can show offscreen scenery through its destination camera.

Mods can use `style.withSurface(new PortalSurface(0.6f, 0.3f, 0.8f, 0x708399, PortalSurface.Blend.NORMAL))`. The operator editor exposes the same values under **Effects → Coating**. The ordinary adaptive and clear styles have zero coating strength.

### Capture history

Use `/optics style nearest history 0 3 0` for a three-second trail half-life. After the destination changes, the captured HDR color retains half of its previous contribution every three seconds. Use `/optics style nearest history 2 0 0` with `/optics style nearest fps 0.5` for a two-second transition between updates. Fades last at most one capture interval. Set the third number to a shutter length in capture intervals (0–2) to soften moving camera or exit edges along their projected displacement. A stationary camera and exit keep their sharpness. Use `history off` to clear all three settings. The default, `history auto`, cross-fades capped nearest-neighbor grids over up to 0.10 seconds. Unrestricted, every-frame grids use live rendering.

The Java equivalent is `style.withHistory(new PortalHistory(fadeSeconds, trailHalfLife, shutter))`. Edit the same settings under **Effects → History**. Captures retain the deepest path's key. A history tap must match that key and fall within valid recorded pixels. The home scene and cycle fills keep their own colors.

### Exact and tiled aperture ownership

`/optics style nearest classification tiles` lets the GPU certify 8×8 interiors of an isolated planar opening. The rasterizer writes the depth of each winning fragment. Occluder intersections and uncertain edge tiles use the exact test. Overlapping roots, children, stepped outlines, shaped cutouts, host masks and volumes use exact ownership throughout. Select `classification exact` for the reference path. This control is independent of both image sampling and silhouette pixelation.

Use `style.withOutline(style.outline().withClassification(PortalOutline.Classification.TILES))` in Java, or **Refresh → Ownership** in the editor. The diagnostic JVM option `-Doptics.portal.compareTiles=true` compares the tiled and exact owner/depth buffers at the same camera, jitter and animation time every 40 presentations with an eligible opening. Either mismatch value gives the first differing pixel index. Both read `-1` for identical buffers.

### Shader-pack effects

`/optics style nearest effect auram:depth_tint 0 1 0 1` gradually tints destination materials green over the first 16 blocks past the entrance. The first three controls select the linear RGB color. The fourth chooses its strength. `/optics style nearest effect auram:hit_kind 0 0 0 1` colors near geometry green, Voxy geometry blue and sky purple during projection. Both are optional. An unrecognized ID leaves the base style active. Clear the selection with `effect off`.

Use `style.withPackEffect(new PortalPackEffect(new ResourceLocation("auram", "depth_tint"), 0, 1, 0, 1))` or edit **Effects → Pack shader**. All four controls accept finite values in [0, 1]. The pack owns the installed GLSL for each ID. The server sends its resource ID and controls. See the [shader author guide](portal-shader-api.md).

### Remote living models

Visible destination regions stream the public model data and equipment of up to 128 living entities per observer within 32 blocks of the region centers. Locally tracked actors use their live client models. Cross-dimension actors use detached models with interpolated position and body angle. Textured Forge entity quads participate in near color and sunlight shadows. A mod renderer that draws directly through OpenGL, uses custom vertex formats, or relies on ticking a client-side companion entity needs its own integration. Items dropped in the world, particles, and non-living entities other than supported Create contraptions are outside this living-model feed.

A fixed image grid applies to visible descendants. When two nested openings specify grids, the coarser projected grid supplies the sample positions and reconstruction filter. Shader hooks still receive the selected entrance’s own UVs.


### Mirror quality and workshop controls

Set `maxNestedProjections` in `config/optics_portals-client.toml` to the number of extra views a directly visible portal, mirror, or camera may show. The default is 7. Set it to 0 to show only the outer projection. At the limit, its scene remains visible behind the omitted opening. The setting accepts whole numbers through 2147483647, including 1024. Visibility, available GPU resources and the scene’s draw distance determine how many views appear. This replaces the mirror-only `mirrorReflectionDepth` setting.

Use `/optics style nearest filter gaussian` or select **Gaussian blur** under **Appearance** to blend neighboring samples. With an image grid the filter samples neighboring grid cells. With density sampling it uses screen pixels. The Blur setting increases the kernel width. **Nearest** keeps hard pixel cells, and **Filtered** retains bilinear reconstruction. Mods can use `style.withFilter(PortalRenderStyle.Filter.GAUSSIAN)` and `style.withHistory(PortalHistory.AUTO)`.

Wand management includes **Destroy…** with confirmation. `/optics list` includes named mirrors, viewers and portal ends. `/optics inspect aim` and `/optics remove aim` select the visible opening within reach. Both also accept `nearest` or an ID. Deleting a linked workshop end leaves the surviving end unlinked. The shape preview animates the draft wisp width and speed. Speed zero freezes the outline.
