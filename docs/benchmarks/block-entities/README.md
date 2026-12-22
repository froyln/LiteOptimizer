# Block entity rendering in Minecraft 1.12.2

This report covers the earlier display list prototype. See the [native mesh comparison](meshing/README.md)
for the current implementation.

## Visual comparisons

The integrated client captured the main framebuffer at client tick 100 with interpolation fixed at
zero. The camera and generated world are the same within each pair. Each image is 1280 × 720.
Click either image to inspect the original capture.

| View | Batching off | Batching on |
| --- | --- | --- |
| Front | [![Front without batching](front-off.png)](front-off.png) | [![Front with batching](front-on.png)](front-on.png) |
| Angled | [![Angled without batching](side-off.png)](side-off.png) | [![Angled with batching](side-on.png)](side-on.png) |

The first comparison exposed a wall banner offset of one third of a block. These captures show
the corrected renderer. The angled view checks sign text, bed legs, patterned cloth, wall mounts
and rotated skulls. One pixel differed by more than two levels in any RGB channel. In the front
view, 40 pixels differed by more than eight levels, all around the ender chest's random particles.
The images are close but not pixel-identical. Still frames don't test animation transitions,
custom packs or other mods.

## Performance test

Only `block_entity_rendering` changed. Both configurations use LiteOptimizer's Sodium renderer
and default resource pack with LiteLoader and no other mods. Each trial starts a new client and
a new integrated-server world, warms up for 10 seconds and records for 20 seconds. The order is
OFF/ON, ON/OFF, OFF/ON. Screenshot mode is disabled for timing. The vanilla profiler runs in
both modes. The block entity column measures `root.gameRenderer.level.entities.blockentities`,
which is part of total frame time and excludes server ticking.

- Ryzen 5 2600, GeForce GTX 1660 SUPER, NVIDIA 620.85.02, OpenJDK 8u514, 2 GiB maximum heap.
- Linux with Xvfb, 854 × 480 window, four chunks, VSync off, unlimited frame rate, clouds off.
  Virtual display overhead contributes to frame times. Absolute FPS will vary on a desktop.
- Build SHA-256 `e487faaee444aa00492f32ea3fb7706db559e6793e01279a2c38cd1807e94ab1`.

### Mixed scene

The scene contains 480 normal or trapped chests, 240 shulker boxes, 480 signs (half with text),
240 bed halves, 240 banners and 240 creeper heads. All 1,920 block entities remained in each
saved world. The camera faces 20 rising steps. These counts describe the world, not the number
of visible pixels or draw calls.

| Run | Frames | FPS | Mean ms | Slowest 1% mean ms | Block entity ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| mixed-off1 | 650 | 32.440 | 30.826 | 47.634 | 6.667 |
| mixed-on1 | 785 | 39.241 | 25.483 | 36.741 | 2.878 |
| mixed-off2 | 654 | 32.691 | 30.589 | 41.851 | 6.429 |
| mixed-on2 | 766 | 38.297 | 26.112 | 35.672 | 3.032 |
| mixed-off3 | 630 | 31.489 | 31.758 | 44.770 | 6.574 |
| mixed-on3 | 770 | 38.489 | 25.981 | 45.731 | 2.946 |
| Median paired change | | +20.97% | -17.33% | -14.76% | -55.19% |

The median FPS gain across paired runs was 20.97%. The median of the three OFF averages was
32.44 FPS and the median of the three ON averages was 38.49 FPS. The ratio of those medians
differs from the median paired change. Block entity rendering took 55.19% less time per frame
by the paired measure. In pair 3, the slowest 1% averaged 45.73 ms with batching and 44.77 ms
without it. These results cover a stationary camera in a dense scene.

### Storage scene

The same steps hold 1,440 alternating normal and trapped chests and 480 shulker boxes. The
chests remain single and all containers stay closed. All six saved worlds retained 1,920 block
entities. This comparison measures rendering while stationary, not inventory transfers.

| Run | Frames | FPS | Mean ms | Slowest 1% mean ms | Block entity ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| storage-off1 | 608 | 30.398 | 32.896 | 59.059 | 4.963 |
| storage-on1 | 762 | 38.056 | 26.277 | 38.724 | 2.282 |
| storage-off2 | 641 | 32.010 | 31.241 | 40.624 | 4.917 |
| storage-on2 | 795 | 39.724 | 25.174 | 33.146 | 2.202 |
| storage-off3 | 616 | 30.778 | 32.491 | 45.113 | 4.743 |
| storage-on3 | 723 | 36.133 | 27.675 | 45.565 | 2.555 |
| Median paired change | | +24.10% | -19.42% | -18.41% | -54.02% |

The median paired FPS gain was 24.10%. Median run averages were 30.78 FPS without batching
and 38.06 FPS with it. Block entity rendering took 54.02% less time per frame by the paired
measure. As in the mixed scene, the slowest 1% improved in two pairs and regressed slightly in
the third. Three pairs per scene are insufficient to predict gains in a different world.

## Reproduce

Use a fresh game directory. Generate a separate world for each run. The generator requires Python 3
with `nbtlib` and refuses to overwrite an existing directory.

```sh
python3 tools/block-entity-scene.py mixed "$GAME_DIR/saves/mixed-off1"
```

Set `block_entity_rendering` in `liteconfig/common/liteoptimizer.json` before launching.
For the example above, use `false` and these JVM flags with a 1.12.2 LiteLoader client.

```
-Dliteoptimizer.parity.world=mixed-off1
-Dliteoptimizer.bench=mixed-off1
-Dliteoptimizer.bench.warmup=10
-Dliteoptimizer.bench.seconds=20
-Dliteoptimizer.bench.profile=1
-Dliteoptimizer.bench.quit=1
```

Save a copy of the effective `liteconfig/common/liteoptimizer.json` as
`bench/mixed-off1.json` when the client exits. Repeat with a fresh name and `true`.
Use the labels in the tables for the other runs. For the storage scene, replace the generator
argument `mixed` with `storage`. The following commands verify the saved
configuration and terrain draw order, then calculate the paired changes.

```sh
python3 tools/block-entity-results.py docs/benchmarks/block-entities/results mixed
python3 tools/block-entity-results.py docs/benchmarks/block-entities/results storage
```

Use `python3 tools/bench-summary.py` with the two
`bench/<label>.csv` files to recalculate frame statistics. The profile is in
`bench/<label>.profile.txt`. Profile mode also creates disposable terrain dumps under
`bench/vtx-<label>`. For visual comparisons use `front` or `side`, set warmup to 4 and
duration to 6, and replace the profile flag with `-Dliteoptimizer.screenshot=<label>`.
