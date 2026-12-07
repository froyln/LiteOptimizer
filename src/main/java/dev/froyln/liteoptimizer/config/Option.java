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
    TILE_ENTITY_REMOVAL("tile_entity_removal", WORLD, false, "O(n) instead of O(n*m) tile entity list removal"),
    PENDING_TICKS_CHUNK_LOOKUP("pending_ticks_chunk_lookup", WORLD, false, "per-chunk index for scheduled ticks on chunk save/unload"),
    ITEMSTACK_IS_EMPTY("itemstack_is_empty", MEMORY, false, "ItemStack.isEmpty without a map lookup"),
    ENTITY_DATA_MANAGER("entity_data_manager", MEMORY, false, "array-backed, lock-free entity data manager"),
    ENTITY_FLUID_CHECKS("entity_fluid_checks", WORLD, false, "skip water/lava scans in sections without fluids"),
    BLOCK_COLLISIONS("block_collisions", WORLD, false, "per-chunk block collision box collection (masa)"),
    HARD_HITBOX_ENTITY_LIST("hard_hitbox_entity_list", WORLD, false, "per-chunk list of collidable entities (boats, shulkers)"),
    ITEM_MERGING("item_merging", WORLD, false, "skip merge search for full item stacks"),
    EQUIPMENT_CHANGE_CHECK("equipment_change_check", WORLD, false, "cheap equipment change detection"),
    CRAMMING_PREDICATE_CACHE("cramming_predicate_cache", WORLD, false, "cache team collision predicate and cramming rule"),
    ENTITY_TYPE_COUNTS("entity_type_counts", WORLD, false, "per-type entity counters for mob spawning"),
    FALLING_BLOCK_MOVEMENT("falling_block_movement", WORLD, false, "early-out movement for idle falling blocks / TNT"),
    FURNACE_RECIPE_CACHE("furnace_recipe_cache", WORLD, false, "cache furnace recipe lookups"),
    RAYTRACE_ALLOCATIONS("raytrace_allocations", WORLD, false, "allocation-free block ray tracing"),
    BLOCKPOS_GARBAGE("blockpos_garbage", WORLD, false, "mutable positions in hot vanilla loops"),
    NBT_TAG_POOLING("nbt_tag_pooling", MEMORY, false, "canonical instances for small NBT tags"),
    STRUCTURE_LOOKUP_INDEX("structure_lookup_index", WORLD, true, "per-chunk index for 'is this position inside a structure' (swamp hut / monument / fortress spawn checks)"),

    // 0.4 FerriteCore
    BAKED_QUAD_DEDUP("baked_quad_dedup", MEMORY, true, "share identical baked quads between models"),
    BLOCKSTATE_PROPERTY_STORAGE("blockstate_property_storage", MEMORY, true, "one neighbour table per block instead of one per blockstate"),

    // 0.6 Sodium II
    MODEL_DISPLAY_LISTS("model_display_lists", RENDER, true, "compile item-frame item and block model draws into display lists"),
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
    GPU_RESOURCE_CLEANUP("gpu_resource_cleanup", MEMORY, true, "GpuTape-style VRAM leak prevention: reap orphaned GL textures, framebuffers, and VBOs on the render thread and free overwritten TextureManager entries"),
    WORLDEDITCUI_LEAK_FIX("worldeditcui_leak_fix", MEMORY, true, "clear WorldEditCUI lastWorld/lastPlayer references on world unload so unloaded worlds can be garbage-collected"),
    VOXELMAP_LEAK_FIX("voxelmap_leak_fix", MEMORY, true, "clear VoxelMap retained World references on world unload so unloaded worlds can be garbage-collected"),
    BAD_OPTIMIZATIONS("bad_optimizations", RENDER, true, "BadOptimizations-style client micro-opts: skip identical lightmap GPU uploads, early-out empty GuiToast, IdentityHashMap entity/TE renderer caches"),
    ASYNC_PARTICLES("async_particles", RENDER, true, "parallel particle vertex staging, per-frame light caching, zero-alloc billboard quads, and chunk-section culling; keep particle ticks on the caller thread"),
    CHUNK_IO_OPTIMIZATION("chunk_io_optimization", WORLD, true, "C2ME-style chunk I/O: remove 10 ms per-chunk save sleep, LRU RegionFileCache eviction, and parallel chunk NBT deflate compression");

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
