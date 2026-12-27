package dev.froyln.liteoptimizer.config;

/**
 * Every switch the config file knows. Pillars ({@link #pillar} == null) are master switches; an
 * optimization is applied only when both its pillar and its own key are true. The key of an
 * optimization is the name of its mixin package: {@code dev.froyln.liteoptimizer.mixin.<pillar>.<key>}.
 */
public enum Option {
    // pillars
    RENDER("render", null, true, "Sodium pillar: terrain render pipeline, culling, textures"),
    WORLD("world", null, true, "Lithium pillar: world/tile-entity/entity logic"),
    AI("ai", null, true, "Lithium pillar: mob AI and pathfinding"),
    MEMORY("memory", null, true, "FerriteCore pillar: heap reductions"),
    BOOT("boot", null, true, "Smooth Boot pillar: lower-CPU, stutter-free, faster startup"),

    // 0.3 Sodium I
    SODIUM("sodium", RENDER, true, "Sodium terrain renderer (ported Vintagium): chunk-graph culling, worker meshing, fixed-function terrain backend, particle culling"),

    // New installs enable only candidates with recorded gain and parity/tradeoff evidence.
    // 0.2 Lithium I (keys exist before the code so the file is stable across versions)
    TILE_ENTITY_REMOVAL("tile_entity_removal", WORLD, true, "O(n) instead of O(n*m) tile entity list removal"),
    PENDING_TICKS_CHUNK_LOOKUP("pending_ticks_chunk_lookup", WORLD, true, "per-chunk index for scheduled ticks on chunk save/unload"),
    SCHEDULED_TICK_BUCKETS("scheduled_tick_buckets", WORLD, true, "group scheduled ticks by time and priority in vanilla ID order"),
    ITEMSTACK_IS_EMPTY("itemstack_is_empty", MEMORY, true, "ItemStack.isEmpty without a map lookup"),
    ENTITY_DATA_MANAGER("entity_data_manager", MEMORY, true, "array-backed, lock-free entity data manager"),
    ENTITY_FLUID_CHECKS("entity_fluid_checks", WORLD, true, "skip water/lava scans in sections without fluids"),
    BLOCK_COLLISIONS("block_collisions", WORLD, true, "per-chunk block collision box collection (masa)"),
    HARD_HITBOX_ENTITY_LIST("hard_hitbox_entity_list", WORLD, true, "per-chunk list of collidable entities (boats, shulkers)"),
    ITEM_MERGING("item_merging", WORLD, true, "skip merge search for full item stacks"),
    EQUIPMENT_CHANGE_CHECK("equipment_change_check", WORLD, true, "cheap equipment change detection"),
    CRAMMING_PREDICATE_CACHE("cramming_predicate_cache", WORLD, true, "cache team collision predicate and cramming rule"),
    ENTITY_TYPE_COUNTS("entity_type_counts", WORLD, true, "per-type entity counters for mob spawning"),
    FALLING_BLOCK_MOVEMENT("falling_block_movement", WORLD, true, "early-out movement for idle falling blocks / TNT"),
    FURNACE_RECIPE_CACHE("furnace_recipe_cache", WORLD, true, "cache furnace recipe lookups"),
    RAYTRACE_ALLOCATIONS("raytrace_allocations", WORLD, true, "allocation-free block ray tracing"),
    BLOCKPOS_GARBAGE("blockpos_garbage", WORLD, true, "mutable positions in hot vanilla loops"),
    UNIFORM_NIBBLES("uniform_nibbles", MEMORY, true, "share uniform light arrays until mutation or raw access"),
    NBT_TAG_POOLING("nbt_tag_pooling", MEMORY, true, "canonical instances for small primitive/string NBT tags and zero-alloc copy() on immutable value tags"),
    STRUCTURE_LOOKUP_INDEX("structure_lookup_index", WORLD, true, "per-chunk index for 'is this position inside a structure' (swamp hut / monument / fortress spawn checks)"),

    // 0.4 FerriteCore
    BAKED_QUAD_DEDUP("baked_quad_dedup", MEMORY, true, "share identical baked quads between models"),
    BLOCKSTATE_PROPERTY_STORAGE("blockstate_property_storage", MEMORY, true, "one neighbour table per block instead of one per blockstate"),

    // 0.6 Sodium II
    MODEL_DISPLAY_LISTS("model_display_lists", RENDER, true, "compile item-frame item and block model draws into display lists"),
    BLOCK_ENTITY_RENDERING("block_entity_rendering", RENDER, true, "bake static storage, signs, beds, banner supports and mob heads into Sodium terrain"),
    TILE_ENTITY_FRUSTUM("tile_entity_frustum", RENDER, true, "skip block entities whose block box is outside the camera frustum"),
    CAMERA_VISGRAPH_CACHE("camera_visgraph_cache", RENDER, true, "reuse the camera section's visibility flood fill until that section changes"),

    // 0.5 Lithium II
    PROPERTY_HASHCODE_CACHE("property_hashcode_cache", WORLD, true, "cache IProperty.hashCode (hashed on every IBlockState.getValue)"),
    HOPPER_ENTITY_LOOKUP("hopper_entity_lookup", WORLD, true, "per-section list of inventory entities for hopper searches"),

    // Smooth Boot & Engine
    SMOOTH_BOOT_THREADS("smooth_boot_threads", BOOT, true, "lower startup and background worker thread priorities and cap worker concurrency to prevent CPU saturation"),
    DEFER_INITIAL_RELOAD("defer_initial_reload", BOOT, true, "skip redundant initial ModelManager/SearchTree reload before LiteLoader registers mod resource packs; keep the initial sound reload"),
    LAZY_SEARCH_TREE("lazy_search_tree", BOOT, true, "defer SearchTree suffix-array building until first search and skip redundant indexing in add()"),
    RESOURCE_PACK_CACHE("resource_pack_cache", BOOT, true, "cache FileResourcePack zip entry sets and avoid stack-trace capture for missing resources"),
    PARALLEL_TEXTURE_LOAD("parallel_texture_load", BOOT, true, "decode and mipmap texture atlas sprites once in parallel on a bounded low-priority worker pool"),
    FAST_RESOURCE_RELOAD("fast_resource_reload", BOOT, true, "RRLS-style faster non-freezing resource reloads: skip unchanged OpenAL restarts and pump Display events"),
    FAST_LANGUAGE_RELOAD("fast_language_reload", BOOT, true, "Language Reload: switch languages in GuiLanguage without triggering a full texture/model/sound refreshResources"),
    SERVER_WORLD_CLEANUP("server_world_cleanup", MEMORY, true, "detach advancement and command listeners when a server stops so closed worlds can be collected"),
    GPU_RESOURCE_CLEANUP("gpu_resource_cleanup", MEMORY, true, "GpuTape-style VRAM leak prevention: reap orphaned GL textures, framebuffers, and VBOs on the render thread and free overwritten TextureManager entries"),
    WORLDEDITCUI_LEAK_FIX("worldeditcui_leak_fix", MEMORY, true, "clear WorldEditCUI lastWorld/lastPlayer references on world unload so unloaded worlds can be garbage-collected"),
    VOXELMAP_LEAK_FIX("voxelmap_leak_fix", MEMORY, true, "clear VoxelMap retained World references on world unload so unloaded worlds can be garbage-collected"),
    BAD_OPTIMIZATIONS("bad_optimizations", RENDER, true, "BadOptimizations-style client micro-opts: skip identical lightmap updates and uploads, early-out empty GuiToast, cache sky/fog colors, and lazy zero-alloc entity shadows"),
    ASYNC_PARTICLES("async_particles", RENDER, true, "parallel particle vertex staging, per-frame light caching, zero-alloc billboard quads, and chunk-section culling; keep particle ticks on the caller thread"),
    CHUNK_IO_OPTIMIZATION("chunk_io_optimization", WORLD, true, "C2ME-style chunk I/O: remove 10 ms per-chunk save sleep, LRU RegionFileCache eviction, and parallel chunk NBT deflate compression"),
    FAST_FONT_RENDERER("fast_font_renderer", RENDER, true, "batch FontRenderer glyph quads and decorations into BufferBuilder draws instead of per-character immediate mode"),
    CACHED_CLOUDS("cached_clouds", RENDER, true, "cache Fast and Fancy cloud meshes in GPU VBOs and translate them instead of re-tessellating every frame"),
    ITEM_MODEL_VBOS("item_model_vbos", RENDER, true, "cache static item model geometry in GPU VBOs for dropped items, GUIs, and entities without display-list lighting drift"),

    // Pack 3: World & AI
    FAST_PATHFINDING("fast_pathfinding", AI, true, "cache blockstate PathNodeType lookups, eliminate BlockPos/EnumSet allocations and PooledMutableBlockPos locks in WalkNodeProcessor, and cache best target distance in PathFinder"),
    FAST_AI_TASKS("fast_ai_tasks", AI, true, "replace LinkedHashSet iteration in EntityAITasks with an array-backed set for zero-allocation mob AI goal ticking and compatibility checks"),
    FAST_GAMERULES("fast_gamerules", WORLD, true, "cache GameRules boolean and integer values in primitive fields and O(1) maps instead of TreeMap string comparisons every tick"),
    FAST_EXPLOSIONS("fast_explosions", WORLD, true, "precompute the 1352 explosion ray step vectors and cache per-explosion blockstate, resistance, and chunk lookups while preserving exact RNG and HashSet order"),
    FAST_HOPPERS("fast_hoppers", WORLD, true, "skip O(N^2) destination.isEmpty() checks for non-hopper inventories, eliminate hopper iterator allocations, and pre-check target slots before copying ItemStacks"),

    // Pack 4: Memory, Boot & Network
    COMPACT_BAKED_MODELS("compact_baked_models", MEMORY, true, "compact SimpleBakedModel quad lists into empty/singleton/trimmed lists and share empty face maps"),
    LAZY_CHUNK_ENTITIES("lazy_chunk_entities", MEMORY, true, "lazily allocate ClassInheritanceMultiMap backing collections so empty chunk sections allocate zero maps, sets, or lists"),
    PARALLEL_MIPMAPS("parallel_mipmaps", BOOT, true, "generate stitched texture atlas mipmap chains in parallel on the bounded boot worker pool before main-thread OpenGL upload"),
    POOLED_PACKET_COMPRESSION("pooled_packet_compression", MEMORY, true, "reuse scratch buffers, zero-copy heap ByteBufs and 21-bit frame slices in Netty packet compression, and release native zlib streams on disconnect"),

    // Pack 6: Client FPS & Stutter
    SKIP_GL_ERROR_CHECK("skip_gl_error_check", RENDER, true, "skip per-frame GL11.glGetError() checks to avoid synchronous GPU pipeline stalls"),
    IDLE_CLIENT_TE_SLEEP("idle_client_te_sleep", RENDER, true, "skip client-side tick updates on idle closed chests, ender chests, and shulker boxes until a block event or neighbor change wakes them"),
    FAST_ANIMATE_TICK("fast_animate_tick", RENDER, true, "skip empty sections and non-overriding blocks in WorldClient.showBarrierParticles while preserving barrier particles and RNG parity"),
    FAST_ENTITY_MODELS("fast_entity_models", RENDER, true, "batch ModelBox quads per ModelRenderer display list without Vec3d allocations and skip zero-offset translates"),
    CHUNK_SECTION_POOLING("chunk_section_pooling", RENDER, true, "pool Sodium ClonedChunkSection instances and backing arrays across chunk rebuilds to reduce GC stutter"),

    // Pack 7: Server MSPT & Cold Boot
    FAST_MOB_SPAWNING("fast_mob_spawning", WORLD, true, "reuse canonical ChunkPos instances, primitive set storage, and pooled BlockPos checks in WorldEntitySpawner"),
    FAST_RANDOM_TICKS("fast_random_ticks", WORLD, true, "optimize WorldServer random block ticks by hoisting profiler/LCG/coordinate lookups and skipping air blocks"),
    PARALLEL_MODEL_LOAD("parallel_model_load", BOOT, true, "preload and parse blockstate and model JSON definitions in parallel on the bounded boot worker pool"),

    // Pack 8: Deeper Rendering, Boot & World
    OCCLUSION_CULLING("occlusion_culling", RENDER, true, "asynchronously ray-cast entities and block entities against cached opaque block sections to cull hidden geometry"),
    HUD_BATCHING("hud_batching", RENDER, true, "batch HUD icon and bar sprite draws in GuiIngame and GuiBossOverlay into shared BufferBuilder draws"),
    PARALLEL_MODEL_BAKE("parallel_model_bake", BOOT, true, "bake block and item models in parallel on the bounded boot worker pool with thread-safe quad deduplication"),
    HIGH_ENTITY_TICK("high_entity_tick", WORLD, true, "single-lookup chunk entity queries, allocation-free entity slice iteration, untracked EntityTrackerEntry fast-paths, and idle item/XP friction skips"),
    FAST_REDSTONE("fast_redstone", WORLD, true, "Alternate Current-style O(V) redstone wire network solver and allocation-free weak power checks"),

    // Pack 9: Starlight, Weather, Worldgen/Fluids & Entity Pre-Filter
    STARLIGHT("starlight", WORLD, true, "Starlight-inspired direct-nibble lighting engine keeping ExtendedBlockStorage.isEmpty honest (auto-disabled if mod-newlight is installed)"),
    FAST_WEATHER("fast_weather", RENDER, true, "cache weather column biome/height data and batch rain and snow into two draws per frame"),
    FAST_WORLDGEN_FLUIDS("fast_worldgen_fluids", WORLD, true, "inline NoiseGeneratorImproved 2D/3D loops bit-for-bit and prune BlockDynamicLiquid flow search with pooled BlockPos"),

    // Pack 10: Entity Shadows, GUI Batching, Portals/ChunkCache, Chunk Sorting & Sound Culling
    BATCHED_ENTITY_SHADOWS("batched_entity_shadows", RENDER, true, "batch entity shadow quads into a single draw per frame and skip unchanged MapItemRenderer texture uploads"),
    FAST_GUI_BATCHING("fast_gui_batching", RENDER, true, "batch container slot counts, durability bars, and cooldown overlays into grouped draws"),
    FAST_PORTALS_PATHCACHE("fast_portals_pathcache", WORLD, true, "index Nether portal blocks per chunk for O(1)-per-chunk Teleporter lookups and pool PathNavigate ChunkCache instances"),
    FAST_CHUNK_TRACKING("fast_chunk_tracking", WORLD, true, "compute PlayerChunkMapEntry distances once per sort using reusable stable merge-sort buffers"),
    FAST_SOUND_CULL("fast_sound_cull", RENDER, true, "skip out-of-range non-streaming linear sounds before UUID generation and OpenAL queueing"),

    // Pack 11: Animated Textures, Chunk Lookup Cache, Sign Text Cache, Villages/Worldgen & Recipe Index
    ANIMATED_TEXTURES_VISIBLE_ONLY("animated_textures_visible_only", RENDER, true, "update only visible animated block/fluid/item/particle atlas sprites each tick"),
    FAST_CHUNK_LOOKUP("fast_chunk_lookup", WORLD, true, "4x4 direct-mapped last-chunk cache in ChunkProviderServer and ChunkProviderClient"),
    FAST_SIGN_AND_TE_RENDER("fast_sign_and_te_render", RENDER, true, "cache formatted sign lines and widths in TileEntitySignRenderer and skip blank lines"),
    FAST_VILLAGES_WORLDGEN("fast_villages_worldgen", WORLD, true, "alloc-free VillageCollection door scans, O(1) villager position set, pooled ChunkPrimer, ThreadLocal IntCache, and O(1) BiomeCache eviction"),
    FAST_RECIPE_LOOKUP("fast_recipe_lookup", WORLD, true, "index standard CraftingManager recipes by ingredient count and rarest item with exact registry-order parity"),

    // Pack 12: Fast BitArray, Idle TileEntities, WorldBorder/EntitySenses, AZDO Instanced Entities & Items/XP Orbs
    FAST_BITARRAY("fast_bitarray", WORLD, true, "specialized 4/8/16-bit BitArray getAt/setAt fast paths and unsigned shifts without Validate overhead"),
    FAST_TILE_ENTITY_TICKS("fast_tile_entity_ticks", WORLD, true, "idle furnace early-out and canSmelt cache, brewing stand empty-bottle short-circuit, and direct section beacon beam scans"),
    FAST_WORLD_MICRO("fast_world_micro", WORLD, true, "cached stationary WorldBorder bounds and O(1) ReferenceOpenHashSet EntitySenses"),
    INSTANCED_ENTITY_MODELS("instanced_entity_models", RENDER, true, "AZDO GPU-instanced ModelRenderer mega-VBO pipeline with GLSL 330 vanilla-lighting shader and automatic Koris/blend/glint fallback"),
    BATCHED_ITEMS_XPORBS("batched_items_xporbs", RENDER, true, "GPU-instanced dropped SimpleBakedModel items and single-draw batched RenderXPOrb billboards"),

    // Pack 13 & 14: GPU/AZDO v2, Async Chunk Read, Fast Worldgen/Queries & Media Decode
    PERSISTENT_RING_BUFFERS("persistent_ring_buffers", RENDER, true, "triple-buffered GL44 persistent-mapped ring buffers with GL32 fence syncs for AZDO instancing and Sodium chunk/command uploads"),
    SODIUM_INDEXED_TERRAIN("sodium_indexed_terrain", RENDER, true, "indexed GL_TRIANGLES terrain rendering via shared static quad EBO and glMultiDrawElementsIndirect plus plane-aware translucent chunk re-sorting"),
    EXTENDED_AZDO_INSTANCING("extended_azdo_instancing", RENDER, true, "per-instance hurt/overlay shading on AZDO models, dynamic block-entity instancing, batched beacon beams, and batched entity nameplates"),
    GPU_INSTANCED_PARTICLES("gpu_instanced_particles", RENDER, true, "GPU-instanced particle billboards using compact 44-byte instances and GLSL 330 vertex-shader expansion"),
    ASYNC_CHUNK_IO_READ("async_chunk_io_read", WORLD, true, "asynchronous ahead-of-time chunk region read and zlib NBT decompression on the bounded chunk I/O pool"),
    FAST_WORLDGEN_AND_QUERIES("fast_worldgen_and_queries", WORLD, true, "allocation-free bit-identical GenLayerZoom/VoronoiZoom, optimized MapGenCaves/Ravine carving, and 16-bit chunk entity slice bitmasks"),
    FAST_MEDIA_DECODE("fast_media_decode", BOOT, true, "fast pure-Java 8-bit PNG decoder with pooled Inflater and in-memory sound URL/OGG byte caching");

    public final String key;
    public final Option pillar;
    public final boolean defaultValue;
    public final String description;

    Option(String key, Option pillar, boolean defaultValue, String description) {
        this.key = key;
        this.pillar = pillar;
        this.defaultValue = defaultValue;
        this.description = description;
    }

    public static Option byKey(String key) {
        for (Option o : values()) {
            if (o.key.equals(key)) {
                return o;
            }
        }
        return null;
    }
}
