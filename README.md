# Optics

Optics is a pure Java 25 library for portal geometry and projection: frames and rigid, similarity and affine transforms, aperture shape masks with a text grammar, a sampled animation model, a portal definition and registry API, and the scan, plate, occlusion, entity and view-stream machinery Wormholes uses to show one place through another. It has no Minecraft, Bukkit or mod-loader types and depends only on fastutil. Wormholes includes it as the `optics/` submodule and ships it inside every distribution.

Build with Java 25 from the repository root: `./gradlew build` compiles and tests, `./gradlew test` runs the tests alone, and `./gradlew publishToMavenLocal` installs `art.arcane:optics:<opticsVersion>` (see `gradle.properties`) in the local Maven repository.

Documentation lives on the Volmit wiki at `/optics`. The [Optics manual](https://github.com/VolmitSoftware/docs/blob/master/optics.md) covers transforms, shapes, animation, portals, crossing, projection, world views, entities, fidelity, ClientView and host interfaces. The [demonstrations](https://github.com/VolmitSoftware/docs/blob/master/optics/12-demonstrations.md) describe the standalone Paper demo plugin and its first-person renderer comparisons.

## Forge 1.20.1 portal controls

To build a named portal, mirror or camera viewer with the in-game GUI, place Portal Blocks and right-click one with the gold wand. See the [creative workshop walkthrough](forge-1.20.1/workshop.md).

For a quick pair on ordinary walls, in creative mode or as an operator, run `/optics wand`. With the wand in hand, right-click two opposite corners on vertical wall faces to set opening A. Both clicks for one opening need the same facing. Repeat at opening B to link the pair. You can change dimensions between openings. Sneak-right-click or run `/optics reset` to cancel an unfinished selection.

To create a 3 × 4 test pair in the current dimension, run this command in a disposable world with clear space around both openings.

```mcfunction
/optics create 0 80 0 south 24 80 0 north 3 4
```

Add `destination minecraft:the_nether` to put the second opening in the Nether. Aim at an opening within block reach and run `/optics inspect`, `/optics edge plain`, or `/optics remove`. You can also pass an endpoint UUID from the link message, for example `/optics remove <uuid>`. Run `/optics edge wispy` to restore the animated edge.

For moving endpoints, mirrors, rotated openings, and block-built windows, see the [Forge portal API and command examples](forge-1.20.1/portal-api.md).

See [LICENSE](LICENSE).
