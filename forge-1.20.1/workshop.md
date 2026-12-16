# Creative portal workshop

Use matching Optics Portals clients and servers on Forge 1.20.1. Enable AuramBliss in the selective test pack or in Auram. The creative inventory's tools tab contains the Portal Wand, Portal Block, Portal Support Block and Portal Camera.

## Build a pair

1. Place five Portal Blocks in a horizontal row. Stack three more above one end to make a vertical L. Right-click a marker with the gold wand.
2. Leave **Cubic** selected to fill the rectangle. Drag the preview to inspect it. Click the shape button to cycle to **Parabolic**, **Volumetric** or **Smooth Volumetric**. For a point or a line, use **Front** to choose the plane. A floor or ceiling works too.
3. Enter a name, leave the type on **Portal**, and click **Create**. The selected markers disappear and a dark opening takes their place. Cancel preserves all the markers. Terrain inside the fitted outline and all support blocks stay in the world.
4. Build and name a second end. Wand-click either opening, choose **Link to…**, and select its peer by name and location. Links work across dimensions. Destination sections begin loading when the entrance is in view. A dark opening becomes a destination view once its center section is available.
5. Wand-click either linked opening. The controls sit on the left so you can see through the portal. Click **Flip East → West** (or the directions shown) to reverse that end without unlinking. The view and travel direction change immediately. Click **Flip** again to undo it. **Cancel** only discards other edits.
6. Walk through. In controls, clear **Allow traversal** and press **Apply** to make that entrance view-only. The opposite entrance retains its own setting. **Unlink** is in the link picker. Relinking disconnects both previous partners.

![Building a named portal pair](qa/evidence/workshop/builder.jpg)

## Choose the shape

| Shape | What the markers define |
| --- | --- |
| Cubic | The inclusive marker bounds. A single layer fills a rectangle. A deeper selection fills a box. |
| Parabolic | A fitted ellipse or ellipsoid enclosing the block corners. An asymmetric selection can tilt the fit. A solid cube of side *s* produces a sphere of radius √3 × *s*/2. |
| Volumetric | Exactly the marked cells. A shell can surround the viewer. A doorway or the gap between two islands keeps its own line of sight. |
| Smooth Volumetric | Rounds the boundary of the marked cells, including bends and inside corners. The preview, projection, wand and traversal use the same fitted mesh. |

Only face neighbors connect. In either volumetric mode a chain of Portal Support Blocks can bridge islands. Supports remain physical, contribute no portal faces and do not travel with the portal. Each connected selection fits inside 32 blocks per axis and supports up to 16,384 exposed marker faces. The workshop reports unloaded boundaries or an oversized selection before conversion.

![The same bent markers rendered as an exact volume, a smooth volume and a curved mirror](qa/evidence/workshop/smooth-volumetric.jpg)

![Nine rendered workshop configurations](qa/evidence/workshop/shapes.jpg)

## Mirrors and viewers

**Mirror** activates as soon as you create it. Walk around a planar mirror to see the reflection from the other side. Each coplanar group of cubic and voxel faces reflects the observer's eye and directions across that group's plane. Disconnected coplanar faces share a camera. The GPU writes the nearest surface depth and ownership, then shades the visible destination geometry in the normal Bliss presentation.

A Smooth Volumetric mirror groups triangles into up to 26 normal directions and reflects each group across a plane through its area-weighted center. Separated patches facing the same direction share that plane.

An ellipsoid uses the fitted surface mesh for coverage and up to 26 tangent planes for reflection. At each patch, the plane touches the ellipsoid where its outward normal equals the patch direction. Reflected objects can jump at patch boundaries. The screenshots compare the exact box reflection with that approximation. A single planar camera loses the change in reflection across a corner. Screen-space reflections alone also lose objects behind the observer. A finer tangent partition increases the number of destination cameras, draw submissions and cropped captures.

![Cube faces and curved mirror approximation](qa/evidence/workshop/mirrors.jpg)

**Viewer** gives you a camera bearing that viewer's ID. Place it while facing the desired scene. The optical origin is the block center, with a 70° vertical camera field of view. The lens model indicates the nearest block direction, while the view retains your exact yaw and pitch. Wand-click the camera to aim again. The picture stays anchored to the display as you walk around it. Spatial viewers use fixed display planes on their faces. A camera omits its own housing from its feed, so a lens aimed down can see the block directly beneath it.

Mine the camera in creative to recover the binding. Until you place the camera again, the viewer shows the scene behind it through a faint moving shimmer. Unlinked portals have the same appearance. **Recover camera** in the viewer controls replaces a lost item. Placing another copy redirects that viewer to the new camera. An old housing or a camera for a deleted viewer can serve as a generic block.

![Fixed-camera view before and after aiming](qa/evidence/workshop/viewer.jpg)

## Tune and move an opening

Wand-click the opening to rename it or adjust **Wisps** (width from 0 to 100 blocks, default 0.16) and **Speed**. **Appearance…** opens the shared style editor. **Image** controls projection resolution, filtering and the three screen-coverage points. **Outline** controls planar masking and edge steps. **Refresh** selects adaptive cadence, every frame, an FPS cap or a frame ratio. Under **Effects**, cycle the effect selector to **Softness** or **Angle quality** for grazing blur or incidence-dependent density and cadence. The style editor's Apply returns to the parent draft. Apply or Create there saves the changes. Operator style commands and mod-driven instability signals use the same service.

**Pick Up** preserves the opening's offset from your eye, including its rotation. Move, turn or pitch. Scroll to adjust reach. Click either mouse button with the wand to place it. Changing slots, losing the wand, dying or disconnecting settles it. You can carry an opening through another portal or teleport between dimensions. Its partner, viewer camera and physical supports stay where they were.

![Moving a mirror across dimensions and observing placement](qa/evidence/workshop/carry.jpg)

Linked ends map their center and facing frames using the same transform as their destination camera. A crossing preserves the player’s size and maps offsets in blocks. Upright rectangular doorways of different heights map the player's usable vertical range from floor to floor and ceiling to ceiling. Walk through the middle if the other end is narrower. Width, headroom and destination collisions still apply.

For a spatial exit, traversal follows the mapped crossing ray to the forward boundary of the actual shape. If that boundary is buried, traversal tries the near boundary along the same ray. If neither position fits, the player continues through the opening locally. Legacy block-volume definitions retain their view-only behavior. Planar and spatial workshop openings can appear inside a portal or mirror. Each visible mirror facet reflects the parent camera.

## Mod integration

Run these calls on the logical server thread. The service operates on saved objects in the same registry that the wand edits. Supplying a blueprint through the API leaves terrain conversion to your mod.

```java
var portals = OpticsPortalsApi.portals(server);
var near = PortalVolume.box(level.dimension(), firstCorner, secondCorner);
var far = PortalVolume.of(otherLevel.dimension(), destinationBlocks);
var entrance = portals.createAuthored("Gallery", AuthoredPortal.Kind.PORTAL,
    new PortalBlueprint(near, PortalBlueprint.Shape.PARABOLIC, Direction.SOUTH),
    true, PortalEdge.WISPY);
var exit = portals.createAuthored("Observatory", AuthoredPortal.Kind.PORTAL,
    new PortalBlueprint(far, PortalBlueprint.Shape.VOLUMETRIC, Direction.NORTH),
    false, PortalEdge.PLAIN);
portals.linkAuthored(entrance.id(), entrance.revision(), exit.id(), exit.revision());
```

Keep IDs for later calls. Read the current revision before editing or relinking. `portals.flipAuthored(id, revision)` returns the updated portal with the opposite front and a new revision. The peer, pose and shape stay in place. A stale change fails without rewiring the pair. Poses use an absolute level, fitted center and quaternion. Geometry stays in marker-local coordinates after movement.

```java
var current = portals.findAuthored(entrance.id()).orElseThrow();
var rotation = current.pose().rotation().rotateY(Math.toRadians(45));
portals.placeAuthored(current.id(), WorkshopPose.of(level.dimension(), newCenter, rotation));
var angle = new PortalQualityCurve.Grazing(35, 80, 0.65f, 0.5f);
var style = portals.renderStyle(current.id()).style();
portals.setRenderStyle(current.id(), style.withQualityCurve(style.qualityCurve().withGrazing(angle))
    .withCadence(new PortalRenderStyle.MaxFps(30)));
```

Use `pickUpAuthored(builder, id)`, `heldPortal(builder)` and `placeHeld(builder)` for the creative grab interaction. A **Viewer** can be aimed through `aimCamera(viewerId, new AuthoredPortal.Camera(level.dimension(), blockPos, yaw, pitch))`; pass null to deactivate it. Subscribe to `WorkshopPortalEvent.Created`, `Changed`, `Removed` and cancellable `Traverse` on the Forge bus. Listen to `PortalStyleEvent` for independent appearance and instability revisions.

For example, register this listener during mod initialization to track a viewer after it moves or its camera is re-aimed:

```java
MinecraftForge.EVENT_BUS.addListener((WorkshopPortalEvent.Changed event) -> {
    var portal = event.portal();
    if (portal.kind() == AuthoredPortal.Kind.VIEWER) {
        LOGGER.debug("Viewer {} at {} now uses {}", portal.id(), portal.pose().center(), portal.camera());
    }
});
```

## Repeat the demonstrations

Use a disposable flat save and the selective shader harness. The pack path supplies the shader, dependencies and launcher libraries. The replay writes its world, logs and frames into a separate working directory. Use the Auram harness’s `tools/aurambliss-qa/build_probe.py` to build the shader smoke probe. Build the production and QA jars with `./gradlew -p forge-1.20.1 build reobfAuthoringQaJar`. For example, with the paths to your local fixtures:

```sh
qa=forge-1.20.1/qa
python3 "$qa/workshop_replay.py" "$qa/workshop-travel.txt" \
  --pack "$AURAM_INSTANCE" --world "$DISPOSABLE_FLAT_WORLD" --java "$JAVA17" \
  --jar forge-1.20.1/build/libs/OpticsPortals-0.1.4.jar \
  --qa-jar forge-1.20.1/build/libs/OpticsPortalsAuthoringQa.jar \
  --probe "$SHADER_SMOKE_PROBE" --work "$REPLAY_DIR"
python3 "$qa/check_workshop.py" travel "$REPLAY_DIR"
```

The travel scene checks the support gap, disabled traversal and carrying a mirror through a rotated ellipsoid. A second, server-driven player then moves a mirror while the recording client watches. The check compares the reflected orange wall before movement and after placement. The carry scene covers the Nether, the wheel and left-click placement. The dedicated `qa/authoring.py` run covers recovery, competing holders, permissions and restart. For rendering, use the shapes, mirrors, viewer and style scenes. Add `--java-option=-Doptics.portal.terrainProbe=true --java-option=-Doptics.portal.captureProbe=true` for the style counters. The bearing and ridge scenes take the selective Create or Neo-Voxy dependencies through `--mod`; the ridge scene uses a world with the marker area indexed by Voxy.

In the 1280 × 720 fixtures, the 1 Hz viewer held 119 of 120 presentations in one sample and kept the purple camera target centered on the display. A separate Voxy replay measured the edited wall at 132.5 blocks through a linked portal. Moving the observer sideways moved the fixed viewer’s screen center from x = 639 to x = 455; its distant marker stayed within three pixels of that center. The Create bearing replay changed more than 5,100 red-arm pixels between poses while its geometry upload count held steady. These counts describe the fixtures and depend on scene coverage and presentation rate.
