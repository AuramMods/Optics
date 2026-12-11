# AuramBliss portal shader API v2

AuramBliss provides `/lib/optics_portal_style.glsl` for screen-space path queries and `/lib/optics_portal_projection.glsl` for resolved projection effects in composite3. The style include defines `OPTICS_PORTAL_STYLE_API`. Use internal framebuffer pixels, including the current jitter. All integer path and effect keys use exact fetches.

| Stage | Inputs available |
| --- | --- |
| Destination geometry | The draw's view ID, camera transform and exit clip. Final per-pixel ownership becomes available after child resolution. |
| Destination material in composite1 | `OPTICS_DESTINATION_MATERIAL(albedo, worldNormal, distancePastEntry, lod, owner)`. The normal is in destination world axes. Distance is in destination blocks. Sky bypasses the material function. |
| Resolved projection in composite3 | `OPTICS_PROJECTION_SAMPLE(linearRadiance, OpticsProjection)` operates on fresh or displayed held content before the surface coating. An ancestor can see its captured child's key even while that child has no draw in the current frame. |
| Surface in composite3 | `OPTICS_SURFACE_COATING(radiance, view, start, normal, policy, missColor)` receives view-space entrance geometry. The built-in tracer samples only eligible opaque pixels in the immediate parent and uses the configured fallback on a miss. |

`opticsDescribePortal(pixel)` returns zero owner for home, including when Optics is absent. `opticsDescribeView(owner)` describes a known live view. The fields include this presentation's owner, parent and outermost entrance indices, a stable 128-bit directed-path key, kind (1 linked, 2 mirror, 3 volume), cycle flag, projected screen fraction and interpolated instability. Use the stable key when retaining a result across frames. A freshly drawn black cycle has its own identity.

In the projection hook, `p.path` describes the surface receiving the effect, and `p.deepestKey` identifies the displayed hit's path. `hitKind` distinguishes near, LOD, sky, cycle and missing data. Cycle fills stay black and bypass artistic shading. `hitBlocks` and `entryBlocks` share the path's destination units. Sky and holes have zero metric hit distance. `entryDepth` is the root aperture's device depth. `entryNormal` uses view axes. `uv` is planar aperture UV or (-1,-1) when unavailable. `density` is the selected linear sampling density. `captureMode` is 0 direct, 1 fresh capture, 2 surface-locked hold, or 3 depth-reprojected hold. `age` is seconds since capture. `clocks.x` advances with presentation. `clocks.y` stays on the recorded capture time while held. A renderer reload starts a new clock timeline.

The sampling include exposes `opticsSampleTransform(37, owner)` for UV to current homogeneous framebuffer coordinates and column 40 for its inverse. In the capture include, `opticsCaptureMatrix(owner, 29)` maps the current pixel to its held surface. Column 32 maps a world-space ray direction into recorded homogeneous pixel coordinates for depth reprojection. These mappings apply only in their corresponding capture mode.

To register another pack effect, assign it a namespaced ID and implement its material or projection function in the shader pack. `opticsEffectParameters(owner)` returns the normalized vec4. Compare `opticsEffectKey(owner)` to the four low-to-high 16-bit words of FNV-1a 64 over the ASCII ID. A Java integration can use `PortalPackEffect.shaderKey()`. The default ID produces zero. Unknown IDs preserve incoming radiance. Only installed shader code executes.

For example, `auram:depth_tint` blends albedo toward the configured RGB by `p.w * smoothstep(0.0, 16.0, distancePastEntry)`. `auram:hit_kind` consumes the resolved projection's hit class, including cached samples. The implementations are in the style and projection includes respectively. Define a hook macro before its include to replace that stage's default function. Give the replacement the same parameter and return types.
