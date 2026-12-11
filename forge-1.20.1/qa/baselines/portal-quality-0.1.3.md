# Optics Portals 0.1.3 in Auram

Forge 47.4.10, Minecraft 1.20.1, Oculus 1.8.0, Java 17, Apple M4 Max with GLA. For the Optics and Voxy releases produced in this work, the downloaded GitHub assets matched the local production builds and installed files. Auram subsequently upgraded Voxy to 0.4.67-beta.1. Its installed SHA-256 matches its GitHub release asset.

| Component | Release source | Installed file | SHA-256 |
| --- | --- | --- | --- |
| [Optics Portals 0.1.3](https://github.com/AuramMods/Optics/releases/tag/v0.1.3) | `4f43723fd28df881a48b0ee6ada7115b15747dbe` | `OpticsPortals-0.1.3.jar` | `5557f5b96b80344ecaa35fd68b7999bae18edefb63ef5deb01ef93b8efbaa8d8` |
| [Neo-Voxy 0.4.66-beta.1](https://github.com/AuramMods/voxy/releases/tag/v0.4.66-beta.1) | `cb94798e88d65cc23ffdc18467aed9ded4051445` | `neo-voxy-0.4.66-beta.1.jar` | `8afe0d6085e3c6ebe2e777d13f3f7362c6a30f977e35138843f5db30e01aef7a` |
| [Neo-Voxy 0.4.67-beta.1](https://github.com/AuramMods/voxy/releases/tag/v0.4.67-beta.1) | `d9b42a72642550c536ccc14c5b2f8f1208856980` | `neo-voxy-0.4.67-beta.1.jar` | `b669554803619a4d4d1687fca23fbad6778b3018dbffd91c3fcbea441bf94c51` |

Auram shader commit `ab6b0f25`, Optics installation `45bf7e7c`, Voxy reader fix installation `a0cb6334ae25c438de197754b6286634b63fe52d`, and subsequent Voxy upgrade `4102318c83c98121ecea2437fafded3ac1ef3565`. The smoke-test copy matched all 972 files under the installed AuramBliss tree, with digest `98849a39ea90c58a20cf50a6c7f68e59366dc41d757449d0e930d99debbd775d`. For this digest, sort the relative file paths, and feed each UTF-8 path, a zero byte and the binary SHA-256 of its contents to SHA-256. The adjacent shader options file had SHA-256 `89476e0536ac4dd5ffe1ee8cde7a1d90d6caa3e7bc9fcfd5baec929b02efb6b8`.

## Renderer measurements

These measurements come from the individual development replays. The frame-time matrix identifies its integration builds and shader hashes. It includes M4 Max GPU and render-thread p50/p95/p99 measurements at native and 0.85 internal scale. Classification showed no consistent timing advantage across both scales. Exact ownership remains the default. [Full-pack matrix](portal-quality-adaptive.json)

| Experiment | Observed result | Reproduction |
| --- | --- | --- |
| Native, 0.75× and 0.5× linear density at constant coverage | 16,432, 9,459 and 4,356 destination lighting samples per presentation | `portal-lighting-grid.txt`, `verify_portal_lighting_grid.py` |
| Direct and forced cropped 1×, fixed time and zero jitter | At 2.470% coverage, the wall region differed by an average 0.14 red, 0.10 green and 0.07 blue out of 255 | `verify_native_capture.py --scene`, then compare the two replay directories |
| Half-rate nested views | Both paths refreshed 60 times in 120 presentations. The parent-world blocker hid the child | `portal-nested-cadence.txt`, `verify_nested_cadence.py` |
| Nested pixel display | The child wall followed the outer display's 50-pixel pitch on three scanlines | `verify_nested_grid.py --scene`, then verify the replay |
| Voxy water and glass at 0.5× | Maximum per-channel mean absolute difference from native was 1.01 for distant water and 1.73 for distant glass. The near-water layer remained present | `optical_parity.py voxy`, then `optical_parity.py voxy --verify REPLAY` |
| Surface-locked half-rate cache, fixed camera | 21,744,000 logical bytes read and 21,744,000 written in a 60-presentation steady interval. Removal released an 819,200-byte atlas and 160×160 cropped G-buffer. The byte counter measures shader image operations and excludes hardware compression and caches | `-Doptics.portal.captureTrafficProbe=true`, `-Doptics.portal.captureProbe=true`, `-Doptics.portal.lightingProbe=true` |
| Masked diamond ore | Remote color on 94.3% of sampled fleck pixels and 1.3% of sampled stone pixels. The 0.1.2 client kept the intact host face | `verify_portal_host.py` and the mixed-version client check |
| Motion blur and coating | Intermediate stripe samples rose from 1.0% stationary to 50.5% moving with shutter enabled. Screen-space reflection hit, fallback, roughness, Fresnel and uncoated controls passed | `verify_portal_history_effects.py`, `verify_portal_coating.py` |

The default curve uses the opening's estimated share of the player screen. At 3%, 0.3% and 0.05%, the linear densities are 1×, 0.75× and 0.5×, refresh ratios are 1, ½ and ⅓, and blur radii are 0, 0.75 and 1.5 internal pixels. Windows use depth reprojection by default. The pixel display preset uses nearest reconstruction and a surface-locked 48×64 grid. Surface coating strength defaults to zero. Volume views occupy the root of a render path. Planar openings can nest, and a repeated path renders black.

Use `/optics style edit nearest` to inspect effective quality and preview changes. [Forge author guide](../../portal-api.md) · [Shader author guide](../../portal-shader-api.md)

A separate nested replay used the released mods and the per-presentation audit in Auram commit `721060e0`. Each of 1,513 consecutive game presentations had exactly one Oculus pipeline start and one finalization, including frames that held the outer image and frames where the inner opening was occluded. The full-pack integration profiles also counted exactly 90 fullscreen final draws in every 90-frame sample. [Nested fixture](../portal-nested-cadence.txt) · [Verifier](../verify_nested_cadence.py)

## Release checks

The external Forge consumer ran against the reobfuscated Optics jar on Java 17. It created and inspected both endpoints, checked style persistence across a dedicated-server restart, removed the pair and exercised creative and survival wand permissions. A separate release replay with the diagnostic counters disabled retained the reference wall within 0.26 mean absolute error per RGB channel.

The first full installation replay contained 588 top-level mod jars and 49 additional jars under the mods directory, plus the QA probe. Forge stopped at startup because Soft Imprints 2.8.0 and Witchery 1.0.3 both redirected the base model and layer draws on `LivingEntityRenderer`. The real instance recorded the same failure. A diagnostic copy excluding Soft Imprints reached a world. Its remote sheep covered 1,210 red pixels at half density and 1,241 at native density, moved 90 pixels and disappeared after despawn. Its moving Create bearing changed 4,436 red wool pixels with stable geometry uploads. Both runs limited Item Particles sprite generation to stone in the disposable client.

That diagnostic copy also reproduced a Neo-Voxy 0.4.65-beta.1 shutdown failure on a dimension change. The local terrain reader called `WorldEngine.free()` while a terrain consumer still held sampled sections. The server accepted the third crossing while the client still rendered Atum. Confirming traversal requires checking both ends of the connection.

With Witchery 1.0.4 and Soft Imprints 2.8.0 installed together, the 0.4.66 Voxy candidate passed four crossings with five matching rendered dimensions and zero foreground activations. The release build contained the same class files as the candidate. Its 128 passing unit tests included holding a section after retirement and finishing a storage read already in flight. One existing test was skipped. The integrated reader now rejects new reads and closes the backing store when borrowers release their final sections.

The subsequent full replay used the downloaded release jars, stock Item Particles settings, all 972 deployed shader files and the installed shader options. All 639 installed jar files, including the transformed dependency cache, matched byte for byte at launch. Their tree digest was `b6b90b53578e8be1ef448f4fe504c3d7430f3b5f854c735911687245ec93f983`. The QA probe was the sole added jar.

- The sheep covered 1,209 red pixels at half density, 1,263 at native density and 1,415 after moving 90 pixels. Both the wool and equipped armor disappeared after removal.
- The three captured Create bearing positions differed by 4,262, 4,076 and 3,984 red pixels in pairwise comparisons. Steady geometry-upload samples stayed at 81. The verifier checks a distinct position in each screenshot and uses telemetry to check upload stability. The production run supplied only two steady contraption log samples, so three log samples would have missed the third pose visible in the screenshots.
- The server recorded all four Atum–Nether crossings in order. The client rendered five matching dimensions with AuramBliss, zero GL errors at those snapshots, null audio and zero foreground activations.

Auram then updated AuramCore to 1.0.329 and removed Grassier Grass. A second full replay matched all 638 jar files in that installation at launch (digest `3ce8c3a719da5957f57b98a38e060ce88cf5d124e862ec2f84399073bd5954ff`). Its surface-locked, nearest-filtered 48×64 mirror reported a 30 Hz cap. The central crop contained 12,333 red and 18,000 yellow reflected marker pixels. Removing the mirror reduced both counts to zero. All 107 audited mirror presentations started and finalized Oculus exactly once. The release then passed all four Atum–Nether crossings again with zero focus activations.

Pack commit `4102318c` updated Neo-Voxy to 0.4.67-beta.1, which includes the read-only terrain retirement fix. The full installation had 638 jar files (589 top-level) with tree digest `9965c1aaf2befddfc6365d38d34c4859dc47aa2fbc1d6a59ce100e2138be558d`. A targeted test with the exact Optics and Voxy releases measured mean absolute RGB differences of 0.93, 0.62, 0.82 for distant water and 1.30, 1.15, 1.93 for distant glass between half density and native. The layer readbacks also detected both near and distant water.

The first full replay at that commit joined the integrated server. Item Particles reported sprite-generation timeouts, including a batch of 3,516 items. Adapt subsequently disconnected the player for a missing client handshake before the portal scenes began. The retry kept all installed jars and the deployed shaders and limited Item Particles' sprite scan to stone in the disposable client. The two earlier full release replays used the ordinary Item Particles configuration.

The 0.4.67 retry passed the remote living-model, moving Create bearing and rapid-return verifiers. The cropped sheep covered 1,257 red pixels, its native centroid differed by 0.38 pixels, and it disappeared after despawn. The red wool tip had three distinct positions with pairwise changes of 3,328, 4,136 and 4,194 pixels while geometry uploads stayed stable. Four server crossings matched five rendered Atum/Nether snapshots. Each snapshot reported a hidden, unfocused window and zero GL errors. The process used the No Output audio device and recorded zero foreground activations.

Use the pack's [hidden replay runner](https://github.com/AuramMods/Auram/tree/721060e0/tools/aurambliss-qa) with a disposable save, its QA probe, the installed shader directory and options, `--full --no-dh --size 1280x720 --near-distance 5` and the scene supplied with `--lifecycle`. The living model scene uses the Nether and the crossing scene uses Atum. For the bearing enable `--java-option=-Doptics.portal.createProbe=true` and insert `server execute as @p at @s run optics style nearest density 0.5` after creating the portal to exercise cropped geometry.

| Replay | Input scene | Verify from the Optics repository root |
| --- | --- | --- |
| Pixel mirror and 30 Hz operator cap | [release-pixel-mirror.txt](../release-pixel-mirror.txt) | `python3 forge-1.20.1/qa/verify_release_mirror.py "$REPLAY"` |
| Remote model, armor, motion and removal | [portal-living.txt](../portal-living.txt) | `python3 forge-1.20.1/qa/verify_portal_living.py "$REPLAY"` |
| Moving Create arm | [create-bearing.txt](../create-bearing.txt) | `python3 forge-1.20.1/qa/verify_create_bearing.py "$REPLAY/console.log"` |
| Four Atum–Nether crossings | [rapid-return.txt](../rapid-return.txt) | `python3 forge-1.20.1/qa/verify_rapid_return.py "$REPLAY"` |

The living model feed covers 32 blocks around each destination region, up to 128 actors per observer. Renderers issuing custom OpenGL draws can require an adapter. The performance measurements establish lower destination work at the same screen coverage. Whole-frame cost also depends on terrain submission, pack activity and capture bandwidth.
