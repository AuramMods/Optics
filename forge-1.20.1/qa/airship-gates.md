# Flying a portal through another portal

Use a **new Creative superflat world** with cheats and flight enabled. The course adds blocks at fixed coordinates. Never run it in a world you want to keep. Give both players and the server the same Auram build: Forge 1.20.1 (47.4.10), Create 6.0.8, Simulated/Aeronautics 1.3.8, Sable 2.0.5-port.1-auram.1, Optics Portals 0.1.18, Portalix 1.3.5 and AuramBliss with the moving-portal history fix. Test the pack configuration first: Embeddium 0.3.31, Oculus 1.8.0, Neo-Voxy 0.4.83-beta.1, TAA and motion blur on.

## Build the course once

Copy the adjacent `airship-gates` directory into the disposable world's `datapacks` folder. `pack.mcmeta` goes directly under `datapacks/airship-gates/`. There are no load or tick functions. Run as a player in the Overworld:

```text
/reload
/gamemode creative
/forceload add -48 -32 31 47
/forceload add 992 -64 1055 31
```

Wait for the chunks to load, then run:

```text
/function optics_qa:course
/tp @s 0.5 91 31.5 0 0
/optics create -15 81 0 south 1009 81 0 south 31 25
/optics create -40 91 35 south -30 91 35 south 2 3
/forceload remove -48 -32 31 47
/forceload remove 992 -64 1055 31
```

The short pair on the west platform is a static control. The large openings are 1,024 blocks apart. Face north (negative Z) from the glass bow. Fly along X=0 through Z=0 and continue north at X=1024. Keep the exit observer to the side, for example `/tp @s 1044 96 12 122 10` while flying. Keep both flight paths clear. No force-load is needed during the test.

1. Put a counted stack in the barrel. Fit a Create seat to the deck and add a powered cog you can see through the hatch. Put two Creative Motors on the outside stern at X=±3, Y=92, Z=39 with their shafts facing south. Mount an Andesite Propeller on each shaft at Z=40. Set equal low speed, using the wrench to reverse thrust if necessary. For a larger rotor, use a Propeller Bearing with at least two sail blocks instead. Keep the swept diameter inside the gate. Use a clutch or stop the motors before launch.
2. Super Glue the 9×6×13 cabin from `-4 90 26` to `4 95 38`, including the roof, posts, barrel, seat and Portal Support. Glue the drives to the stern too. Place a Physics Assembler against the hull outside the glued selection. Hold use and pull its lever. Check for a single hovering craft. Add more Levitite on top if extra machinery makes it sink. For pitch, roll and yaw, vary the two drives or add a vertical drive off center. Start slowly and keep a pilot aboard.
3. After assembly, shoot one color at the middle of the cabin's quartz wall from inside. Shoot the other at the west platform's quartz wall from the platform with the other mouse button. Use the same gun and owner. Aim at the lowest two clear cells, with space for your feet. Fly between locations to place the second color. Replace a color while banking, then remove its backing. Check the single mark, the linked view and removal separately.
4. Test the workshop separately. Reset the gun with its reset binding. On the cabin floor at local course Z=34 place a three-wide row of Portal Blocks next to the existing Portal Support, then add two markers above one end to form a 3×3 L. The support must share a face with a marker and stay on the ship. Wand-click a marker, select **Cubic**, **Portal**, name it `Cabin` and click **Create**. Repeat at the L on the platform, name it `Base`, then wand-click **Link to…** and choose the peer. Keep both sides clear. Repeat with the hatch built before assembly, gluing the remaining support into the craft. Only the markers disappear.

## What to check

| Run | Expected result |
| --- | --- |
| Stationary control, then one minute of acceleration, banking and braking | Hold the base camera still. The red and yellow posts, deck seam and window edges stay fixed in the aperture. Outside towers and horizon move. Step sideways for parallax. A stationary crewmember sees a stable base. No held frames, ghost trails, repeated hull or missing glass. |
| Base observer and pilot, near then beyond 320 blocks | Keep one person at the platform while the pilot flies past the far gate or takes a long detour. Check crew, cog, propellers, daylight, weather and a single changed hull block. Approach again, turn away, remove the link and disconnect. The old hull and portal must not linger. |
| Boarding | Walk and jump both ways at speed. Test a hatch sweeping across a stationary player, an off-center pass while turning, a blocked exit, a near miss and reaching through. Expect one crossing, matching relative speed and no bounce, deck fall or launch. A tilted 1×2 hole may not fit an upright player. Use the larger workshop opening for extreme banks. |
| Two ends | Build another hatch on the same deck, then on a second assembled craft. Link and move independently. Split the support onto a separate glued section, disassemble and reassemble, save, restart and relog. Check that the hatch follows its support, suspends while unavailable and does not migrate to the nearest ship. |
| Bow, retreat and handoff | With observers beside both planes, creep halfway in, reverse before the midpoint, then cross fully, turn and return. Repeat fast and diagonally with a seated pilot, standing rider, mob, barrel and linked hatch. The leading portion appears at the exit, the trailing portion stays at entry, and neither doubles at handoff. Check steering, shaft speed, seat, inventory count, passengers, hatch link and momentum. |
| Refusals | Try a wider hull, a narrow or holed workshop mask, or build a solid wall at the destination plane while nobody is in transit. Try a world tether, then remove it. Refusal must leave one intact craft and crew on the approach side. Remove the obstruction. Join two internal bodies with a physical joint and check both travel together without an unrelated nearby ship. |
| Delayed updates | On a disposable test network delay or withhold Sable motion packets across handoff, then release out of order. The craft must not interpolate across the gap or snap back. Disconnect and reconnect both clients. The deterministic packet tests below also cover reordering without network tools. |
| Controls | Repeat a static pair, train, Create bearing, ordinary flight away from gates and an existing player dimension link. Disable TAA and blur for comparison. Check native hull rendering with shaders off, then restore AuramBliss for the full portal view. |

## Scope

Portalix retains its single-dimension rule. Optics openings, including API openings and workshop shapes, use a ship UUID and local support. Use one unambiguous support per hatch. A view-only surface, mirror or viewer does not gain travel. DimDoors owns its own door and rift travel. Its Optics view adapter has no transferable opening. Wormhole, custom Nether portals, NetherPortalFix, Waystones, DimensionTeleport and elevators do not expose an owned Optics pair with a rigid opening and support. This does not convert those teleporters.

Ship transit needs stationary, freestanding, equal-size, unit-scale, planar links in one dimension. Do not use a moving gate, gun hole, mirror or screen. Only one side simulates the entire craft while it straddles the plane. Fit and obstruction checks are conservative, including moving-part bounds. Release external joints and ropes first. Subscriptions are bounded to 16 ships and 192 nonempty remote hull sections per observer. Use matching clients. Unsupported shader programs without the cut uniform retain native hull drawing rather than dropping the ship. The full destination image needs the matching AuramBliss path.

From the Optics root run `./gradlew -p forge-1.20.1 test --tests '*PortalFrameTest' --tests '*VesselGateTest'`. From PortalGun run `./gradlew test --tests '*MountedGunTest'`. These check transforms, packet order, conservative fit, clipping and relative contact. They do not measure in-game frame pacing or confirm multiplayer visuals.
