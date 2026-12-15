# Optics Portals for Forge 1.20.1

Build from the Optics root with `./gradlew -p forge-1.20.1 build`. The production jar is `forge-1.20.1/build/libs/OpticsPortals-<version>.jar`. The build compiles the checked-out Optics sources into the mod, relocates them, then downgrades and reobfuscates the archive for Java 17 and Forge 47.4.10.

Build, name and link an opening with the [creative workshop walkthrough](workshop.md). It also covers fixed cameras, mirrors and carrying.

For Sable and Create Aeronautics, see [mounting a doorway and flying through a gate](qa/airship-gates.md). The optional test datapack builds a cabin and a flight course in a disposable world.

See the [portal API guide](portal-api.md) for Java and command examples covering animation, rotation, mirrors, shapes and block-built windows.

## Dimensional Doors

With DimDoors 5.4.4 and AuramBliss, Optics automatically shows the destination of nearby linked dimensional portals, open doors and detached rifts. Looking at a gateway never chooses a random link or creates a pocket. If DimDoors hasn't picked a destination yet, use the gateway normally first.

Optics replaces the native surface only when the destination terrain and lighting are ready. While loading or without a projection, the detached rift's crack stays at most one block wide. DimDoors still controls travel, locks, particles, growth and decay. A detached rift shows a view but doesn't become a walk-through door.

## Make a test pair

1. In Creative mode or as an operator, get the **Portal Wand** from Tools & Utilities or run `/optics wand`.
2. Right-click opposite corners on the same wall face. The opening occupies the cells immediately in front of that face.
3. Select another opening the same way. It can be in another dimension. The wand links the pair after the fourth click.
4. Use `/optics inspect` or `/optics remove` while aiming at either opening. Both commands accept either endpoint's UUID. Sneak and right-click or run `/optics reset` to clear an unfinished selection.

For a walk-through pair, leave enough clearance on both sides of each opening. The server uses the fitted portal shape and checks the destination for collisions before moving the player.

The command below creates two openings in the current dimension. Each coordinate names the lowest world-coordinate cell of the opening. The example creates a pair of vertical openings two blocks wide and three blocks tall.

```text
/optics create 0 64 4 east 18 64 4 west 2 3
/optics create 0 64 4 east 18 64 4 west 2 3 destination minecraft:the_nether
/optics list
/optics edge plain
/optics edge wispy
/optics edge <endpoint-uuid> plain
/optics edge <endpoint-uuid> wispy 0.24 1.5
/optics shape <endpoint-uuid> ring(1,0.53)
/optics shape <endpoint-uuid> full
```

Aim at either opening within block interaction reach to change the edge without a UUID. Use `/optics shape aim` followed by the shape to change the opening you're aiming at. Wisps accept an amplitude of 0 to 100 blocks and an animation speed of 0 to 8. A speed of zero freezes the edge pattern. The server saves both settings with the pair. To edit a ring by aim, point at the rim.

Optics resolves aperture ownership on the GPU and draws streamed opaque and cutout destination terrain into AuramBliss's main G-buffer. Paths share resident section meshes. The server supplies time, weather, and dimension metadata on an optional channel. Near meshes use the biome sampled at the destination opening for tint.

The matching AuramBliss sources shade all visible paths in one frame pipeline. Portal lighting uses the destination's sun, shadows, sky, block light, and biome fog. The original entry depth clips source-world translucency. Destination glass and water use weighted transparency and stop at the next aperture or the visible terrain. Matching AuramCore builds supply spatial weather, RF routes, and Vapor fields. Bliss can light destination Vapor with the destination's LPV.

With matching Neo-Voxy builds, singleplayer and dedicated-server portals draw destination LODs through the same aperture. Voxy uses a separate far depth buffer and tests against the near meshes. Dedicated streams can import saved columns as the observer opens a portal. Cameras share compatible destination meshes. A steady portal camera can also reuse its Voxy draw list while the terrain stays unchanged.

Nested openings use the same ownership mask and G-buffer. A child tests against its parent's near and Voxy depth, then updates ownership only inside that parent's winning samples. Each path can show seven nested projections by default. At its limit, the last view shows the world behind the next opening. The optional graph channel discovers links as the client demands scenes within 96 blocks of an exit. Each observer can request up to 128 nested endpoints, and each nested layer can submit up to 192 additional views, within the GPU’s lighting texture capacity. The original version 2 root-view channel stays available.

Create shafts and cogs use Flywheel's baked models with speed and angle offset from the destination server. Contraptions and train carriages stream geometry separately from their interpolated poses. The matching Neo-Voxy and Optics builds share Create motion data across the near and distant renderers, including articulation for moving carriages and bogeys. Their geometry stays on the GPU while they move. With the matching Cubism fork, carriage and bogey poses follow folded track in the portal destination frame.

## Dedicated-server smoke test

Pass a Java 17 executable, a Forge 47.4.10 server installation, and the reobfuscated jar to `qa/authoring.py`. The script creates a disposable world and checks creating, inspecting, changing, saving, reloading and removing a pair.

Build the optional wand test with `./gradlew -p forge-1.20.1 reobfAuthoringQaJar`. Pass the resulting `OpticsPortalsAuthoringQa.jar` to the script's `--wand-probe` option to verify Creative use, Survival permission denial, independent selections and reset. The probe uses server-side Forge players and the registered item's real interaction handler.

## AuramBliss aperture replay

See [Portal loading and frame pacing](../docs/portal-loading.md) for the loading policy, measured results, limitations and separate correctness replays.

For loading performance use `--lifecycle forge-1.20.1/qa/portal-loading.txt --command-gap 0.15 --size 1280x720 --near-distance 5 --max-fps 60 --seconds 2 --timeout 550 --java-option=-Doptics.portal.loadTrace=true` with the hidden runner described here. Start each trial in a new directory on a copy of the same flat save (seed `2468013579`, structures off). Keep shader options and mod versions fixed. Do not enable readback probes. Add `--java-option=-XX:StartFlightRecording=settings=profile,dumponexit=true,filename=/absolute/path/trial.jfr` for GC and worker samples. Run `python3 forge-1.20.1/qa/portal_loading.py /path/to/trial1 /path/to/trial2 /path/to/trial3` for JSON.

`minecraft/portal-load.csv` covers the level render loop from before any commands. Each row records start-to-start wall and render-thread CPU intervals, asynchronous GPU timestamp spans for the level pass (`-1` if unavailable), overlapping stage timings and work counters. The analyzer includes eight frames of lead-in, a fixed two-second activation window, all frames through closing the view, and a settled control. Times start at camera demand. `center_ms` marks drawable geometry, `views_ms` the first aperture submission and `visible_ms` confirmed coverage. `settle_ms` is the last observed loading activity followed by 30 quiet frames, not a render fence. A null value means the sample did not demonstrate quiescence. The final scene opens two roots and a nested view. Compare like scenes and controls, not pooled frames across openings.

Wispy outlines use the last captured animation time while a portal image is held. Camera motion, TAA jitter and foreground occlusion stay live. With NumPy, ModernGL and an EGL OpenGL 4.3 context, run `python3 forge-1.20.1/qa/verify_held_edges.py /path/to/AuramBliss/shaders` to replay the aperture and capture shaders without launching Minecraft. This checks jittered edges, mirror path changes and isolation between atlas slots and volume faces.

Use Auram's hidden `tools/aurambliss-qa/run.py` with a disposable flat save, the AuramBliss pack, the runtime Optics jar, and the Auram QA probe. Supply `--lifecycle forge-1.20.1/qa/apertures.txt` and `--java-option=-Doptics.portal.maskProbe=true`. Run `python3 forge-1.20.1/qa/verify_apertures.py /path/to/replay/console.log` after the client exits. The fixture reads the integer mask for a visible opening, places a wall in front of it, then removes the wall. The readback is intended for QA and should be off during performance measurements.

Use `--lifecycle forge-1.20.1/qa/aperture-shapes.txt` at `--size 1280x720` with the mask probe. Set `TAA=false` and `MOTION_BLUR=false` in the replay's shader options to hold the pixel grid fixed. Run `python3 forge-1.20.1/qa/verify_aperture_shapes.py /path/to/replay/console.log` to check the ring hole and compare its plain, frozen and animated edges.

Use `--lifecycle forge-1.20.1/qa/portal-history.txt` with TAA and motion blur enabled. Run it at `--size 1280x720` with both native rendering and `TAA_UPSCALING=true` plus `SCALE_FACTOR=0.85`. Run `python3 forge-1.20.1/qa/verify_portal_history.py /path/to/replay` with Pillow installed. The replay pans across a wisp-edged ring and captures the first frame after it closes.

With the same runner use `--lifecycle forge-1.20.1/qa/sections.txt` to exercise destination block and light delivery. Run `python3 forge-1.20.1/qa/verify_sections.py /path/to/replay/minecraft/logs/debug.log`. The player stays in the Overworld while the client receives and updates Nether sections. Turning away releases the sections from the client cache.

Use `--lifecycle forge-1.20.1/qa/terrain.txt` with both `--java-option=-Doptics.portal.maskProbe=true` and `--java-option=-Doptics.portal.terrainProbe=true`. The replay uses a flat disposable save and builds recognizable structures in remote Overworld chunks and in the Nether. Run `python3 forge-1.20.1/qa/verify_terrain.py /path/to/replay/console.log` to check occlusion, destination depth, and uploads. Inspect the final frames in `minecraft/bliss-frames` for the foreground fence, the wool edit, and the effect of source-world glass in front of and behind the entry plane.

Use `--lifecycle forge-1.20.1/qa/voxy-portal.txt` with the matching remapped Neo-Voxy jar and `--java-option=-Doptics.portal.terrainProbe=true`. Run at `--size 1280x720 --near-distance 5`. The replay builds an Overworld wall 132 blocks from the destination camera and observes it from the Nether. It edits the wall and then removes the pair before photographing the wall from the same pose in the Overworld. Run `python3 forge-1.20.1/qa/verify_voxy_portal.py /path/to/replay/console.log` with Pillow installed.

To check source-world water against a mirror, run `qa/voxy-shore-mirror.txt` with AuramBliss, its compatibility mod, and Neo-Voxy on a disposable flat save. Use `--size 960x540 --near-distance 3` and the pack's TAA upscaling settings. Run `python3 forge-1.20.1/qa/verify_voxy_shore_mirror.py /path/to/replay` to compare the reflected wall with and without a distant pool and measure brightness variation on reflected grass.

For the dedicated equivalent, copy the fixture world without its Voxy databases and run it with both production-format test jars. Start the test player in the Nether at `0.5 81 5.0 180 0`. Create the pair and change the wall from the server console using the commands in `voxy-portal.txt`. Join from a fresh hidden client with `--server 127.0.0.1:25565`. Capture the wall through the portal before and after the edit, then remove the pair before visiting the Overworld for the direct capture. The verifier uses the same capture names and checks that the portal submitted the wall at the expected distance.

Generate the nested scene with `python3 forge-1.20.1/qa/nested_portals.py --generate /path/to/scene.txt`. Set `maxNestedProjections = 17` in the disposable client’s `config/optics_portals-client.toml`. Use the scene as the lifecycle file with a disposable flat save, `--size 1280x720 --near-distance 5`, and `--java-option=-Doptics.portal.terrainProbe=true`. The scene places a colored marker behind 17 openings, blocks the first nested opening from inside the Nether, then adds a link back to the start. Run `python3 forge-1.20.1/qa/nested_portals.py --verify /path/to/replay/console.log` with Pillow installed.

With Create 6.0.8 installed, run `--lifecycle forge-1.20.1/qa/create-rotation.txt` at `--size 1280x720 --near-distance 5` with `--java-option=-Doptics.portal.createProbe=true`. A creative motor turns a cog outside the main camera's chunk range. Run `python3 forge-1.20.1/qa/verify_create_rotation.py /path/to/replay/console.log` with Pillow installed to check the captured motion and geometry uploads.

Use `--lifecycle forge-1.20.1/qa/create-bearing.txt` with the same options to power and remove a Create bearing beyond the player's chunk range. Run `python3 forge-1.20.1/qa/verify_create_bearing.py /path/to/replay/console.log` to check the moving wool tip and resident mesh.

Use `--lifecycle forge-1.20.1/qa/traversal.txt` with the Auram QA probe to move a Survival player through portal pairs. The replay checks that an obstructed exit sends the player back to the entry, that a rotated exit changes the player's position and facing, and that a Nether exit changes the player's dimension and position.

Replay `qa/smooth-volume-particles.txt` with AuramBliss, the workshop QA mod, AsyncParticles and FancyBlockParticles. Run `python3 qa/verify_smooth_volume_particles.py /path/to/replay` to compare the bent outlines and check both airborne dust and block debris in front of and behind the opening. Use `qa/precipitation-aperture.txt` with AuramCore and Atum for driven sand and rain against a Nether destination.

Use `qa/portal-volumes.txt` at 1280×720 with AuramBliss and Neo-Voxy. Run `python3 forge-1.20.1/qa/verify_portal_volumes.py /path/to/replay` to check the outside depth cut, inside view, live edits, mirror and floor traversal. The motion replay in `qa/portal-motion.txt` captures a rising exit, a tilted and spinning entrance, and player traversal through an offset opening. Both scenes build structures in a disposable world.

For a matched native-density G-buffer comparison, generate the scene with `python3 forge-1.20.1/qa/verify_native_capture.py --scene`. Run it twice using the same save, options and camera with the terrain probe enabled. Use `-Doptics.portal.directReference=true` for the first run and `-Doptics.portal.nativeCaptureReference=true` for the second. Pass the two replay directories in that order to the same verifier. It checks actual draw routing, matched projected area, the remote wall's contrast and RGB difference.

Use `qa/portal-living.txt` in a disposable world to compare a dyed sheep and equipped armor stand through an Overworld-to-Nether portal, move the sheep, then remove both actors. Run `python3 forge-1.20.1/qa/verify_portal_living.py /path/to/replay` at 1280×720 with the default textures. The fixture deliberately puts the actors in a freshly cleared room so stale opaque LODs are visible if the near-section handoff fails.

For the nested pixel display, run the scene printed by `python3 forge-1.20.1/qa/verify_nested_grid.py --scene` at 1280×720, native scale, with TAA and motion blur off. Pass the replay directory to the same script to verify that the inner wall follows the outer display’s texel boundaries.

Use `qa/rapid-return.txt` with the pack's AuramBliss probe and Atum installed to test two round trips between Atum and the Nether. The fixture sends normal player movement packets across the entrance and checks the rendered dimension after every crossing. Its spectator camera avoids displacement by nearby mobs.
