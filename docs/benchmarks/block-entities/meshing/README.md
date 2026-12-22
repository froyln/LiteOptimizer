# Native block entity meshes in LiteOptimizer

## Results

On a Ryzen 5 2600 and GTX 1660 SUPER, the median of three runs was slightly higher for
mixed scenes and lower for storage. The median slowest 1% frame time was worse in both scenes.

| Scene | LiteBlockEntities FPS | Native FPS | Change in median FPS | Slowest 1% mean ms, reference / native |
| --- | ---: | ---: | ---: | ---: |
| Mixed | 39.25 | 40.47 | +3.1% | 36.45 / 43.77 |
| Storage | 44.66 | 40.48 | −9.4% | 30.82 / 41.94 |

The previous batching prototype scored 37.51 FPS mixed and 35.94 FPS storage in one fresh
run each. Those single trials provide context only. The [geometry counts](results/geometry.csv)
show 25,920 native storage quads versus 25,716 for LiteBlockEntities. Omitting hidden faces
reduced native storage geometry by 18.2% from 31,680 quads. The remaining FPS gap needs
further profiling. The three mixed runs vary enough that the small lead may be noise.

The tables below take the median of three percentage changes by run index.
The overview above compares each renderer's median directly.

### Mixed

| Run | Frames | FPS | Mean ms | Slowest 1% mean ms | Block entity ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| mixed-lbe1 | 793 | 39.645 | 25.224 | 37.644 | 1.245 |
| mixed-final1 | 810 | 40.465 | 24.713 | 47.427 | 0.450 |
| mixed-lbe2 | 786 | 39.253 | 25.476 | 36.404 | 1.308 |
| mixed-final2 | 792 | 39.584 | 25.263 | 43.768 | 0.430 |
| mixed-lbe3 | 768 | 38.373 | 26.060 | 36.445 | 1.272 |
| mixed-final3 | 881 | 44.034 | 22.709 | 29.526 | 0.398 |
| Median paired change | | +2.07% | -2.03% | +20.23% | -67.13% |

### Storage

| Run | Frames | FPS | Mean ms | Slowest 1% mean ms | Block entity ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| storage-lbe1 | 883 | 44.135 | 22.658 | 33.669 | 0.008 |
| storage-final1 | 840 | 41.979 | 23.821 | 41.468 | 0.009 |
| storage-lbe2 | 919 | 45.911 | 21.781 | 28.494 | 0.008 |
| storage-final2 | 810 | 40.480 | 24.703 | 44.179 | 0.010 |
| storage-lbe3 | 894 | 44.659 | 22.392 | 30.820 | 0.009 |
| storage-final3 | 769 | 38.447 | 26.010 | 41.935 | 0.011 |
| Median paired change | | -11.83% | +13.42% | +36.06% | +22.22% |

## What changed

Sodium now uploads static block entities with the section's cutout geometry. The section snapshot
captures model poses, atlas sprites and plain ASCII glyphs on the render thread. Workers emit those
vertices with the section's light values. Closed containers and supported decorations leave the
per-frame tile entity list. Opening a container triggers a rebuild. Vanilla draws the animation
until the lid settles and another rebuild restores the closed model. Banner cloth still animates
independently. Cross-section double chests, unsupported sign formatting, player skins, dragon
heads and nonstandard renderers keep the vanilla path.

For default chest textures the mesh omits the inside of the lid, the covered opening and
the back of the latch. Single chests also omit their bottom face when a solid opaque block is
directly below. Custom packs retain interior faces because they can reveal those surfaces.

## Visual checks

| Camera | Default renderer | Native mesh |
| --- | --- | --- |
| Front | [Default](../front-off.png) | [Native](mesh-front.png) |
| Angled | [Default](../side-off.png) | [Native](mesh-side.png) |

These are Minecraft 1.12.2 framebuffer captures at 1280 × 720 and client tick 100. The final front and angled images differed from their earlier default captures by more than
30 levels in any RGB channel at 116 and 64 pixels respectively, out of 921,600 each.
The comparisons include random ender chest particles.
Baked directional shading, texture sampling and terrain draw distance can differ from vanilla.
The [LiteBlockEntities capture](lbe-front.png) checks that the reference mod rendered the same scene.

A second in-game check exercised state changes in the final build. The double chest was
[closed](closed.png), then [open behind the inventory](open.png), then [closed again](reclosed.png).
A server command changed a [blank sign](before.png) to [Edited](edited.png) without a chunk
reload. These captures check the resulting poses and text. They do not establish frame-by-frame
animation timing or compatibility with third-party texture packs.

## Test setup

The reference client uses LiteBlockEntities 1.0.1 alongside the previous LiteOptimizer build
with `block_entity_rendering` off. Native runs use the new build with that option on and no
LiteBlockEntities. Both use the same Sodium renderer, other optimization settings, default pack,
Java 8, 2 GiB heap, LiteLoader, four chunks, VSync off, unlimited FPS, 854 × 480 and Xvfb.
Virtual display overhead is included. Runs are sequential, with a fresh world, 10 seconds of
warmup and 20 seconds recorded per run. The vanilla profiler runs throughout recording.
Its block entity section excludes work moved to terrain rendering and asynchronous builds.
Use full-frame FPS to assess the net effect.

The [world generator](../../../../tools/block-entity-scene.py) creates 1,920 block entities per
scene. Mixed contains 480 chests, 240 shulker boxes, 480 signs, 240 bed halves, 240 banners and
240 creeper heads. Storage contains 1,440 chests and 480 shulker boxes. Both cameras are stationary.
These tests do not measure flight, frequent rebuilds or shader packs.

| Artifact | SHA-256 |
| --- | --- |
| Native build | `3b91e165fc637e20e3661edeb702defa0439e5f3f46ef3ea346dc92f981c1671` |
| Previous build | `e487faaee444aa00492f32ea3fb7706db559e6793e01279a2c38cd1807e94ab1` |
| LiteBlockEntities 1.0.1 | `7951d6c2c97c8d48694bd36d8a7a552d39af528e7eefbddd2d16b75b6d87929d` |

## Reproduction

Use the [earlier launch instructions](../README.md#reproduce) with a fresh save for every label.
For the `lbe` labels, load LiteBlockEntities and the previous build with the native option off.
For `final`, load only the native build and enable the option. The reference runs finished before
the final build was measured. The run numbers match trials by index, not by simultaneous or
interleaved execution. Small differences can reflect machine load. The slowest 1% column reports
the mean duration of the slowest frames. Lower milliseconds and higher FPS are better.

```sh
python3 tools/block-entity-results.py docs/benchmarks/block-entities/meshing/results mixed --reference
python3 tools/block-entity-results.py docs/benchmarks/block-entities/meshing/results storage --reference
```

The validator checks frame counts against the profile headers, terrain draw order and the
effective optimization switches. The retained data includes frame durations, section profiles,
draw lists and configs. The generated worlds and binary vertex dumps are disposable.
