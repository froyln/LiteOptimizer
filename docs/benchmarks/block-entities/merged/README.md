# Merged storage meshes

## Results

| Renderer | Median FPS | Median slowest 1% mean ms | Cutout quads |
| --- | ---: | ---: | ---: |
| Previous LiteOptimizer | 35.70 | 59.07 | 25,920 |
| LiteBlockEntities | 40.15 | 40.99 | 25,716 |
| Merged LiteOptimizer | 42.22 | 32.57 | 17,280 |

The merged build's median FPS was 18.3% higher than the previous build and 5.2% higher
than LiteBlockEntities. It trailed LiteBlockEntities in the first round. Trial times varied
substantially, especially in the last round. Three rounds cannot establish a consistent FPS lead.

All three dumps per renderer gave the same quad counts across nine cutout sections.
At 112 bytes per quad, merging saved 945 KiB of vertex data versus the previous build.
The profiler’s block entity section excludes terrain draws and worker mesh construction.

The table below takes the median of percentage changes within each round. The summary above
compares medians directly. Lower frame times are better.

| Run | Frames | FPS | Mean ms | Slowest 1% mean ms | Block entity ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| storage-base1 | 828 | 41.367 | 24.174 | 31.312 | 0.010 |
| storage-new1 | 845 | 42.221 | 23.685 | 32.215 | 0.010 |
| storage-lbe1 | 865 | 43.220 | 23.138 | 31.215 | 0.009 |
| storage-base2 | 663 | 33.106 | 30.206 | 74.253 | 0.013 |
| storage-new2 | 856 | 42.787 | 23.372 | 32.570 | 0.009 |
| storage-lbe2 | 803 | 40.150 | 24.907 | 40.985 | 0.011 |
| storage-base3 | 714 | 35.697 | 28.013 | 59.073 | 0.021 |
| storage-new3 | 762 | 38.085 | 26.257 | 42.956 | 0.011 |
| storage-lbe3 | 576 | 28.787 | 34.737 | 82.252 | 0.022 |
| Median paired change vs base | | +6.69% | -6.27% | -27.28% | -30.77% |
| Median paired change vs lbe | | +6.57% | -6.16% | -20.53% | -18.18% |

## What changed

Closed chests use one continuous quad per side. The atlas copies the visible rows of the lid
and body to a strip beginning at row 48. This preserves the original top, bottom and latch.
Closed shulkers use the same approach, combining the complementary cutouts in the four rows
where the lid overlaps the base. Their outer shell now has six faces. The renderer keeps
separate model caches for merged default skins and the original resource-pack geometry.
Animated storage still uses the existing live renderer.

## Visual checks

Minecraft rendered each view at 854 × 480 at client tick 100 before timing began.
The difference count uses a threshold of more than 30 levels in any RGB channel out of
409,920 pixels. Ender chest particles can vary between frames.

| Camera | Previous | Merged | Pixels above threshold |
| --- | --- | --- | ---: |
| Front | [Previous](../directional/front.png) | [Merged](front.png) | 9 |
| Angled | [Previous](../directional/side.png) | [Merged](side.png) | 5 |
| Storage | [Previous](shotbase.png) | [Merged](shotnew.png) | 68 |

## Reproduction

Use the [world generator and launch flags](../README.md#reproduce) for storage, with a fresh
world per launch. Each world contains 1,440 chests and 480 shulkers. Runs used Java 8,
a 2 GiB heap, the default pack, four chunks, unlimited FPS, VSync off, 854 × 480 and Xvfb
with an NVIDIA GTX 1660 SUPER. Each client warmed up for ten seconds and recorded for
twenty seconds with profiling enabled. The stationary camera does not measure chunk rebuilds
in flight or opening many containers. A virtual display can affect total frame time.

| Label | Build | SHA-256 |
| --- | --- | --- |
| base | Directional culling | `fa28166b3643b5515ec4cb55ee85e41e80aa6a02dd80d67945515f07ae5f2a79` |
| new | Merged storage | `573f919566ef109d1b0e5a810e7dfe038758997de660e406f94d6540597af064` |
| lbe | LiteBlockEntities 1.0.1 | `7951d6c2c97c8d48694bd36d8a7a552d39af528e7eefbddd2d16b75b6d87929d` |

The reference uses the new LiteOptimizer build with its block entity renderer disabled
and LiteBlockEntities loaded. Both other modes enable the native renderer and omit the
reference mod. Runs rotate within each round to distribute early and late slots evenly.

1. base1, new1, lbe1
2. new2, lbe2, base2
3. lbe3, base3, new3

```sh
python3 tools/block-entity-results.py docs/benchmarks/block-entities/merged/results storage --merged
```
