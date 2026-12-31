# LiteOptimizer

A client optimization mod for **Minecraft 1.12.2 + LiteLoader**. Faster terrain rendering,
less repeated work in item-frame scenes, lower model/blockstate memory use, and targeted
optimizations for singleplayer's integrated server — packaged in one `.litemod` with no
additional runtime dependencies beyond LiteLoader.

## 1.2.14

Crash and performance fixes.

- CPUs with many cores no longer fill memory with finished chunk meshes faster than the
  game can upload them.
- Turning the camera quickly rebuilds far fewer chunk sections, so FPS drops less.
- Fixes the `Cannot use Buffers when Array Buffer Object is enabled` crash with vertex
  array objects ([#110](https://github.com/froyln/LiteOptimizer/pull/110)).
- Fixes a startup crash when LiteOptimizer loads before Koris.
- Mobs, double chests, banners, moving pistons and open shulker boxes no longer vanish
  when only part of them is hidden.
- Blocks at y 255 shade the column below them again.
- Textures and buffers whose ID was reused are no longer deleted by the cleanup code.

## 1.2.13 · Pack 15

Fixes [#108](https://github.com/froyln/LiteOptimizer/issues/108), a Java 8 verification failure
that could leave clients on “Logging in…”. Both zoom layers now use typed array returns.
Fuzzy zoom keeps its own selection rules.

Pack 15 reduces allocations in movement, farm scans, targeting and terrain generation.
It also shares common NBT keys, packs uniform section rows and skips portal scans when
a local palette rules out every portal state.

Eligible opaque Sodium meshes can use fenced, persistently mapped worker staging.
Instancing now covers selected vanilla armor, glint, animated tile models and flat
chest or shulker inventory icons. Shader, custom renderer and hardware checks keep
fallback paths available. Previous-frame depth culling stays off because newly
visible geometry can be absent from the previous depth buffer.

## What it optimizes

The table highlights options enabled by default. The generated config lists every option
and describes its effect in `_help`.

| Area | Optimization | What changes |
|---|---|---|
| Startup | `lazy_search_tree` | Builds the search index on first use. |
| Texture loading | `parallel_mipmaps` | Generates mipmaps for eligible textures on worker threads. |
| Terrain | `sodium` | Vintagium/Sodium-derived terrain pipeline with worker meshing, chunk visibility traversal and a fixed-function rendering backend. |
| Item frames | `model_display_lists` | Reuses compiled item/block model geometry for item-frame draws instead of tessellating the same models each frame. |
| Block-entity rendering | `tile_entity_frustum` | Skips eligible block-entity draws outside conservative camera bounds. Ticking is unaffected. |
| Camera visibility | `camera_visgraph_cache` | Reuses the camera section's visibility flood fill until the camera block or section data changes. |
| Blockstate memory | `blockstate_property_storage` | Shares an indexed state-transition table per block container instead of a Guava table per state. |
| Model memory | `baked_quad_dedup` | Shares identical baked model quads during model loading. |
| Property lookups | `property_hashcode_cache` | Caches immutable block-property hash codes used by blockstate lookups. |
| Hopper searches | `hopper_entity_lookup` | Maintains per-section inventory-entity lists to narrow hopper searches while preserving candidate order. |
| Chunk saving | `chunk_io_optimization` | Compresses batches of pending saves in parallel. |
| Mob AI | `fast_ai_tasks` | Reduces work when scheduling AI tasks. |
| Structure queries | `structure_lookup_index` | Indexes structure bounds by chunk for spawning-related position queries. |
| Frame pacing | `skip_gl_error_check` | Skips per-frame `GL11.glGetError()` pipeline stalls (`-Dliteoptimizer.gl_error_check=true` re-enables). |
| Client block entities | `idle_client_te_sleep` | Sleeps idle closed chests, ender chests, and shulker boxes until woken by a block event or neighbor change. |
| Display ticks | `fast_animate_tick` | Skips empty/unloaded sections and non-overriding blocks in `WorldClient.showBarrierParticles` with RNG parity. |
| Entity models | `fast_entity_models` | Batches `ModelBox` quads per `ModelRenderer` display list without `Vec3d` allocations and skips zero translates/empty lists. |
| Chunk snapshots | `chunk_section_pooling` | Pools Sodium `ClonedChunkSection` instances and backing arrays across chunk rebuilds. |
| Mob spawning | `fast_mob_spawning` | Reuses canonical `ChunkPos` instances in a primitive set and pooled `BlockPos` checks in `WorldEntitySpawner`. |
| Random ticks | `fast_random_ticks` | Hoists profiler/LCG/coordinate lookups in `WorldServer.updateBlocks` and skips air blocks. |
| Parallel model load | `parallel_model_load` | Preloads and parses blockstate and model JSON definitions in parallel on the bounded boot pool. |
| Parallel model bake | `parallel_model_bake` | Bakes block, multipart selector, and item models in parallel with thread-safe quad deduplication. |
| Occlusion culling | `occlusion_culling` | Asynchronously ray-casts entities and block entities against cached opaque sections, with an O(1) Sodium section-graph entity pre-filter (fails open on close targets, players, shadows, and uncached sections). |
| HUD batching | `hud_batching` | Batches consecutive `GuiIngame` and `GuiBossOverlay` sprite draws into dedicated `BufferBuilder` uploads. |
| High-entity ticks | `high_entity_tick` | Single chunk-map lookups, alloc-free slice loops, untracked `EntityTrackerEntry` fast paths, and idle item/XP friction skips. |
| Fast redstone | `fast_redstone` | Alternate Current-style O(V) redstone wire solver and alloc-free 4-bit weak power checks (toggle off if testing vanilla dust update order / CCE suppressors). |
| Scheduled ticks | `scheduled_tick_buckets` | Groups entries by time and priority, retains entry ID order and vanilla duplicate checks, and restores a live tree for external views. |
| Nibble storage | `uniform_nibbles` | Shares uniform dark and bright arrays. Writes detach shared data and raw access gives callers a private, stable array. |
| Lighting engine | `starlight` | Starlight-inspired direct-nibble lighting engine on a 5×5 chunk grid with 16-level descending buckets and burst-coalesced `checkLightFor` queuing (`StarlightBatchQueue`) with automatic read/packet/save/tick flushes; keeps `ExtendedBlockStorage.isEmpty()` honest and auto-disables if `mod-newlight` is installed. |
| Weather rendering | `fast_weather` | Caches the 21×21 weather column grid once per second and batches rain and snow into two draws per frame (compatible with Koris shader weather passes). |
| Worldgen & fluids | `fast_worldgen_fluids` | Bit-for-bit scalar-inlined `NoiseGeneratorImproved` 2D/3D loops and branch-and-bound BFS `BlockDynamicLiquid` slope checks with pooled `BlockPos`. |
| Entity shadows & maps | `batched_entity_shadows` | Batches entity shadow quads into one draw per frame (auto-deferring to Koris shader packs and shadow passes) and skips unchanged 128×128 `MapItemRenderer` uploads. |
| Container GUI batching | `fast_gui_batching` | Batches container slot stack counts, durability bars, and cooldown overlays in `GuiContainer.drawScreen`. |
| Portals & path caches | `fast_portals_pathcache` | Lazy per-chunk Nether portal block index for `Teleporter.placeInExistingPortal` and per-thread `ChunkCache` pooling for `PathNavigate`. |
| Chunk tracking | `fast_chunk_tracking` | Precomputes player distances once per entry and uses a reusable-buffer stable merge sort in `PlayerChunkMap.tick()`. |
| Sound distance culling | `fast_sound_cull` | Culls out-of-range non-streaming linear sounds before UUID allocation and OpenAL queueing in `SoundManager.playSound`. |
| Animated textures | `animated_textures_visible_only` | Finishes wiring Sodium's `animate_only_visible_textures` toggle so only visible/sampled animated block, fluid, item, and particle sprites update each tick. |
| Chunk lookup cache | `fast_chunk_lookup` | Adds a 4×4 direct-mapped cache in front of `ChunkProviderServer` and `ChunkProviderClient` chunk map lookups while preserving `unloadQueued` semantics. |
| Sign text cache | `fast_sign_and_te_render` | Caches split/formatted sign lines and centered widths in `TileEntitySignRenderer` and skips blank lines until text, NBT, or font flags change. |
| Villages & worldgen | `fast_villages_worldgen` | Scans `VillageCollection` doors from pre-fetched chunk sections with O(1) villager tracking, pools `ChunkPrimer`, uses `ThreadLocal` `IntCache`, and evicts `BiomeCache` entries in O(1). |
| Recipe index | `fast_recipe_lookup` | Indexes standard shaped and shapeless `CraftingManager` recipes by ingredient count and rarest item with exact registry-order parity and dynamic fallbacks. |
| Chunk bit packing | `fast_bitarray` | Unrolled single-word and power-of-two `BitArray` read/write fast paths, bulk `WorldSlice` `System.arraycopy`/`Arrays.fill`, and integer fixed-point `SmoothBiomeColorBlender` short-circuits. |
| Tile-entity ticks | `fast_tile_entity_ticks` | Idle furnace early-out and `canSmelt()` cache, brewing stand empty-bottle/reagent short-circuit, and direct-section `TileEntityBeacon` beam and pyramid scans. |
| World micro-paths | `fast_world_micro` | Caches stationary `WorldBorder` bounds and replaces linear `EntitySenses` sight lists with O(1) identity hash sets. |
| Instanced entities | `instanced_entity_models` | AZDO GPU-instanced `ModelRenderer` mega-VBO pipeline (`GLSL 330` + `GL43.glMultiDrawArraysIndirect` with `GL31` fallback), automatically deferring to Koris shaders, blend passes, hurt flashes, and custom models. |
| Items & XP orbs | `batched_items_xporbs` | GPU-instanced dropped `SimpleBakedModel` items and single-draw batched `RenderXPOrb` billboards (auto-deferring to Koris shaders and custom models). |
| Persistent ring buffers | `persistent_ring_buffers` | Triple-buffered `GL44`/`ARB_buffer_storage` persistent-coherent mapped rings with linear segment sub-allocation and `GL32` rollover fences for Sodium upload/uniform/indirect buffers and instanced renderers. |
| Indexed terrain | `sodium_indexed_terrain` | Switches Sodium terrain to a shared static quad `GL_ELEMENT_ARRAY_BUFFER` (`GL_TRIANGLES` + `glMultiDrawElementsIndirect`) with plane-aware translucent re-sorting that skips unchanged GPU uploads. |
| Extended AZDO instancing | `extended_azdo_instancing` | Adds exact hurt-overlay shading to the instanced entity shader, extends AZDO instancing to dynamic block entities, and batches beacon beams and entity nameplates. |
| GPU instanced particles | `gpu_instanced_particles` | Compact 44-byte-per-particle `GLSL 330` GPU-instanced billboard pipeline (`glDrawArraysInstanced`) with quaternion rotation and persistent ring streaming. |
| Async chunk read | `async_chunk_io_read` | Prefetches upcoming player chunks via `RegionFileCache.getRegionFileIfExists` and decompresses zlib NBT on the shared IO pool, invalidating entries on save/flush. |
| Fast worldgen & queries | `fast_worldgen_and_queries` | Allocation-free bit-identical `GenLayerZoom`/`GenLayerVoronoiZoom`, single-lookup cave block checks, and a 16-bit chunk entity slice bitmask with raw-access invalidation. |
| Fast media decode | `fast_media_decode` | Pure-Java PNG fast path for 8-bit non-interlaced textures (with exact `ImageIO` fallback for color/gamma edge cases) and bounded in-memory sound URL/OGG byte caching. |

World logic optimizations affect the **integrated server in singleplayer**. They cannot speed up
a remote server that does not run this mod. Memory savings and rendering improvements apply to
the client.

## Whole-mod benchmarks

With LiteOptimizer’s release defaults enabled, average FPS rose by **52.3% in forward flight**
and **95.0% in a stationary storage scene**. Both scenes also showed shorter frame times
during the slowest 1% of frames. Sampled integrated-server tick times changed little.

The October 20, 2026 tests compared **all optimizations off** with **the defaults enabled**
on the same Minecraft and LiteLoader setup. These results describe the build tested that day.
Each scene had three paired runs with 30 seconds of warmup and 60 seconds of recording per run.

The table shows median values from each mode, with the disabled results first.
Percentages are the median of the three paired changes. RD means render distance in chunks.

| Scene | Average FPS | Average frame time | Slowest 1% mean frame time | Sampled integrated-server MSPT |
|---|---:|---:|---:|---:|
| B1 storage, RD10; entities suppressed | 138.1 → 267.6 (**+95.0%**) | 7.240 → 3.737 ms (**−48.7%**) | 12.205 → 7.086 ms (**−40.4%**) | 4.105 → 3.713 ms (**−3.0%**) |
| B6 forward flight, RD16; 0.5 blocks/tick | 247.6 → 377.2 (**+52.3%**) | 4.038 → 2.651 ms (**−34.3%**) | 15.920 → 7.456 ms (**−53.5%**) | 3.417 → 3.419 ms (**+0.0%**) |

FPS gains ranged from **48.7% to 54.1%** in flight and **61.9% to 95.3%** in storage.
The charts show each mode’s median and range. Sampled milliseconds per tick (MSPT) cover
the singleplayer integrated server only. Sampling can miss ticks.

![Dark chart comparing average frame time with all optimizations off and defaults on](docs/benchmarks/charts/whole-mod-frame-time-2026-10-20-dark.png)

![Dark chart comparing average FPS with all optimizations off and defaults on](docs/benchmarks/charts/whole-mod-fps-2026-10-20-dark.png)

![Dark chart comparing slowest 1 percent frame time](docs/benchmarks/charts/whole-mod-slowest-1pct-2026-10-20-dark.png)

![Dark chart comparing sampled integrated-server tick time](docs/benchmarks/charts/whole-mod-mspt-2026-10-20-dark.png)

Measurements used a Ryzen 5 2600, GTX 1660 SUPER, Java 8u504, 1920×1080, VSync off and the
technical LiteLoader stack. Minecraft's maximum 260 FPS setting (unlimited) was selected.
Results depend on scene and hardware. The test worlds are unavailable.

See the [whole-mod report](docs/benchmarks/2026-10-20/README.md) for raw measurements,
settings, build hashes and calculations. The [benchmark archive](docs/benchmarks/README.md)
keeps individual feature tests separate.

## Install

1. Install Minecraft **1.12.2** with **LiteLoader 1.12.2** and Java 8.
2. Build the mod below, or use an artifact when one is published.
3. Put the built `.litemod` from `build/libs/` in your instance's `mods/1.12.2/` folder.
4. Launch the game. No server plugin or mod is needed.

This is a LiteLoader mod, not a Forge `.jar` or Fabric mod. Do not install another Sodium/Vintagium
terrain renderer alongside it. `starlight` replaces vanilla lighting cleanly and keeps
`ExtendedBlockStorage.isEmpty()` honest (unlike `mod-newlight`, which forces it `false`). If
`mod-newlight` is still installed, `starlight` automatically disables itself at startup to avoid
conflicts; remove or disable `mod-newlight` to use `starlight`.

## Configuration

The main config is `liteconfig/common/liteoptimizer.json` in the Minecraft instance. It is written
on first launch; `_help` describes each key. The five master switches
are `boot`, `render`, `world`, `ai` and `memory`. Each controls its entire group.
For example, this valid JSON disables only the item-frame display-list feature while leaving
missing keys at their defaults:

```json
{
  "model_display_lists": false
}
```

Restart after editing: mixins are selected at startup. Malformed config falls back to defaults.

Renderer settings are in `liteconfig/common/liteoptimizer-sodium.json` and the video options UI.
All 97 options in `liteoptimizer.json` and the Sodium GPU flags (`use_chunk_multidraw`,
`use_compact_vertex_format`, `use_block_face_culling`, `use_fog_occlusion`, `use_entity_culling`,
`use_particle_culling`, `allow_direct_memory_access`) default to `true` on new installs and can be
toggled per option or from Video Settings.

## Build from source

Requires **JDK 8**. The Gradle 4.10.3 wrapper and ForgeGradle 2.3 do not support running this build
on a modern JDK. Set `JAVA_HOME` to your Java 8 installation:

```bash
export JAVA_HOME=/path/to/jdk8
./gradlew build
```

Output: `build/libs/liteoptimizer-liteloader-1.12.2-1.2.14.litemod`.
Once dependencies are cached, use `./gradlew build --offline`. A fresh checkout needs network
access to the legacy Forge/Sponge dependencies. Source targets Java 8, MCP `stable_39` and
LiteLoader's Mixin 0.7.5 runtime. No MixinExtras or MaLiLib dependency is required.

## Credits and license

Licensed under **LGPL-3.0-or-later**; bundled components retain their own licenses and copyright
notices. See [LICENSE](LICENSE) and [license texts](licenses/).

The terrain port derives from **Vintagium and Sodium 0.4**, originally by JellySquid/CaffeineMC
and contributors. Other code and ideas draw from **carpetmod112, FoamFix, VintageFix, Lithium,
FerriteCore, VanillaFix, ParticleCulling, Valkyrie and better-biome-blend**. Repackaged **JOML** is
MIT licensed. Upstream authorship and source headers are retained.
