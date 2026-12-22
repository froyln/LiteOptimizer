# Directional culling for static block entities

This follow-up compares the [first native mesh build](../meshing/README.md) with
directional culling and fewer idle animation checks. Both builds enable
`block_entity_rendering`. Neither loads LiteBlockEntities.

## Visual checks

| Camera | Previous | Directional | Pixels differing by more than 30 in any RGB channel |
| --- | --- | --- | ---: |
| Front | [Previous](basefront.png) | [Directional](front.png) | 11 |
| Angled | [Previous](baseside.png) | [Directional](side.png) | 0 |

Minecraft captured each 854 × 480 frame at client tick 100. Ender chest particles can vary.
The close views check model appearance. The distant storage sections exercise face rejection.

## Storage benchmark

Use the [same scene and JVM flags](../README.md#reproduce) with the option on throughout.
The order was base1, new1, new2, base2, base3, new3. Each launch used a fresh save,
four chunks, 854 × 480, VSync off, Java 8, a 2 GiB heap and Xvfb. The client warmed up for
10 seconds and recorded for 20 seconds. The vanilla profiler was active. This stationary
camera test excludes rebuild cost during movement. Three pairs cannot establish a small gain.

| Build | SHA-256 |
| --- | --- |
| base | `3b91e165fc637e20e3661edeb702defa0439e5f3f46ef3ea346dc92f981c1671` |
| new | `fa28166b3643b5515ec4cb55ee85e41e80aa6a02dd80d67945515f07ae5f2a79` |

```sh
python3 tools/block-entity-results.py docs/benchmarks/block-entities/directional/results storage --directional
```

| Run | Frames | FPS | Mean ms | Slowest 1% mean ms | Block entity ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| storage-base1 | 795 | 39.721 | 25.176 | 52.108 | 0.013 |
| storage-new1 | 815 | 40.716 | 24.561 | 43.778 | 0.011 |
| storage-base2 | 687 | 34.325 | 29.133 | 57.143 | 0.016 |
| storage-new2 | 718 | 35.860 | 27.886 | 46.342 | 0.012 |
| storage-base3 | 742 | 37.062 | 26.982 | 57.245 | 0.012 |
| storage-new3 | 747 | 37.322 | 26.794 | 51.962 | 0.013 |
| Median paired change | | +2.50% | -2.44% | -15.99% | -15.38% |

The median paired FPS change was +2.50%. Comparing the two median FPS values directly gives
37.06 versus 37.32 (+0.70%). The mean duration of the slowest 1% of frames fell in all three
pairs, with a median paired change of −15.99%. The spread between trials exceeds the FPS
improvement. This does not establish parity with LiteBlockEntities.

All three new storage dumps contained the same 25,920 cutout quads as the first baseline
when compared as unordered 112-byte records per section. Within each section the new
quads followed Sodium's directional order. Solid terrain retained vertex order, positions,
colors and texture coordinates. Some lightmap values differed on the spawn platform.

For this camera, the section bounds exclude south-facing quads everywhere, west-facing
quads in the western column, east-facing quads in the eastern column and upward quads
in the two higher rows of sections. Counting those face groups in the dumps predicts
9,664 fewer submitted quads (37.3%). This is an estimate from geometry and visibility
rules, not a hardware counter. The model data stays resident for camera movement.
