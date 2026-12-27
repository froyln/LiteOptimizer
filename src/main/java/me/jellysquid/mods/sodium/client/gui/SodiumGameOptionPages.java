package me.jellysquid.mods.sodium.client.gui;

import com.google.common.collect.ImmutableList;
import me.jellysquid.mods.sodium.client.gui.options.*;
import me.jellysquid.mods.sodium.client.gui.options.control.ControlValueFormatter;
import me.jellysquid.mods.sodium.client.gui.options.control.CyclingControl;
import me.jellysquid.mods.sodium.client.gui.options.control.SliderControl;
import me.jellysquid.mods.sodium.client.gui.options.control.TickBoxControl;
import me.jellysquid.mods.sodium.client.gui.options.named.AttackIndicator;
import me.jellysquid.mods.sodium.client.gui.options.named.GraphicsMode;
import me.jellysquid.mods.sodium.client.gui.options.named.ParticleMode;
import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.config.Option;
import me.jellysquid.mods.sodium.client.gui.options.storage.LiteOptimizerOptionsStorage;
import me.jellysquid.mods.sodium.client.gui.options.storage.MinecraftOptionsStorage;
import me.jellysquid.mods.sodium.client.gui.options.storage.SodiumOptionsStorage;
import net.minecraft.client.Minecraft;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;

import org.lwjgl.opengl.Display;

import java.util.ArrayList;
import java.util.List;

public class SodiumGameOptionPages {
    private static final SodiumOptionsStorage sodiumOpts = new SodiumOptionsStorage();
    private static final MinecraftOptionsStorage vanillaOpts = new MinecraftOptionsStorage();
    private static final LiteOptimizerOptionsStorage liteOpts = new LiteOptimizerOptionsStorage();

    public static OptionPage general() {
        List<OptionGroup> groups = new ArrayList<>();

        groups.add(OptionGroup.createBuilder()
                .add(OptionImpl.createBuilder(int.class, vanillaOpts)
                        .setName(new TextComponentTranslation("options.renderDistance"))
                        .setTooltip(new TextComponentTranslation("sodium.options.view_distance.tooltip"))
                        .setControl(option -> new SliderControl(option, 2, 32, 1, ControlValueFormatter.quantity("options.chunks")))
                        .setBinding((options, value) -> options.renderDistanceChunks = value, options -> options.renderDistanceChunks)
                        .setImpact(OptionImpact.HIGH)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .build())
                .add(OptionImpl.createBuilder(int.class, vanillaOpts)
                        .setName(new TextComponentTranslation("options.gamma"))
                        .setTooltip(new TextComponentTranslation("sodium.options.brightness.tooltip"))
                        .setControl(opt -> new SliderControl(opt, 0, 100, 1, ControlValueFormatter.brightness()))
                        .setBinding((opts, value) -> opts.gammaSetting = value * 0.01F, (opts) -> Math.round(opts.gammaSetting * 100.0F))
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, vanillaOpts)
                        .setName(new TextComponentTranslation("sodium.options.clouds.name"))
                        .setTooltip(new TextComponentTranslation("sodium.options.clouds.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.clouds = value ? (opts.clouds == 0 ? (opts.fancyGraphics ? 2 : 1) : opts.clouds) : 0,
                                (opts) -> opts.clouds != 0)
                        .setImpact(OptionImpact.LOW)
                        .build())
                .build());

        groups.add(OptionGroup.createBuilder()
                .add(OptionImpl.createBuilder(int.class, vanillaOpts)
                        .setName(new TextComponentTranslation("options.guiScale"))
                        .setTooltip(new TextComponentTranslation("sodium.options.gui_scale.tooltip"))
                        .setControl(option -> new SliderControl(option, 0, 3, 1, ControlValueFormatter.guiScale()))
                        .setBinding((opts, value) -> opts.guiScale = value, opts -> opts.guiScale)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, vanillaOpts)
                        .setName(new TextComponentTranslation("options.fullscreen"))
                        .setTooltip(new TextComponentTranslation("sodium.options.fullscreen.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> {
                            opts.fullScreen = value;

                            Minecraft client = Minecraft.getMinecraft();

                            if (client.isFullScreen() != opts.fullScreen) {
                                client.toggleFullscreen();

                                // The client might not be able to enter full-screen mode
                                opts.fullScreen = client.isFullScreen();
                            }
                        }, (opts) -> opts.fullScreen)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, vanillaOpts)
                        .setName(new TextComponentTranslation("options.vsync"))
                        .setTooltip(new TextComponentTranslation("sodium.options.v_sync.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> {
                            opts.enableVsync = value;
                            Display.setVSyncEnabled(opts.enableVsync);
                        }, opts -> opts.enableVsync)
                        .setImpact(OptionImpact.VARIES)
                        .build())
                .add(OptionImpl.createBuilder(int.class, vanillaOpts)
                        .setName(new TextComponentTranslation("options.framerateLimit"))
                        .setTooltip(new TextComponentTranslation("sodium.options.fps_limit.tooltip"))
                        .setControl(option -> new SliderControl(option, 5, 260, 5, ControlValueFormatter.fpsLimit()))
                        .setBinding((opts, value) -> opts.limitFramerate = value, opts -> opts.limitFramerate)
                        .build())
                .build());

        groups.add(OptionGroup.createBuilder()
                .add(OptionImpl.createBuilder(boolean.class, vanillaOpts)
                        .setName(new TextComponentTranslation("options.viewBobbing"))
                        .setTooltip(new TextComponentTranslation("sodium.options.view_bobbing.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.viewBobbing = value, opts -> opts.viewBobbing)
                        .build())
                .add(OptionImpl.createBuilder(AttackIndicator.class, vanillaOpts)
                        .setName(new TextComponentTranslation("options.attackIndicator"))
                        .setTooltip(new TextComponentTranslation("sodium.options.attack_indicator.tooltip"))
                        .setControl(opts -> new CyclingControl<>(opts, AttackIndicator.class, new ITextComponent[] { new TextComponentTranslation(AttackIndicator.OFF.getTranslationKey()), new TextComponentTranslation(AttackIndicator.CROSSHAIR.getTranslationKey()), new TextComponentTranslation(AttackIndicator.HOTBAR.getTranslationKey()) }))
                        .setBinding((opts, value) -> opts.attackIndicator = value.getId(), (opts) -> AttackIndicator.byId(opts.attackIndicator))
                        .build())
                .build());

        return new OptionPage(new TextComponentTranslation("stat.generalButton"), ImmutableList.copyOf(groups));
    }

    public static OptionPage quality() {
        List<OptionGroup> groups = new ArrayList<>();

        groups.add(OptionGroup.createBuilder()
                .add(OptionImpl.createBuilder(GraphicsMode.class, vanillaOpts)
                        .setName(new TextComponentTranslation("options.graphics"))
                        .setTooltip(new TextComponentTranslation("sodium.options.graphics_quality.tooltip"))
                        .setControl(option -> new CyclingControl<>(option, GraphicsMode.class))
                        .setBinding(
                                (opts, value) -> opts.fancyGraphics = value.isFancy(),
                                opts -> GraphicsMode.fromBoolean(opts.fancyGraphics))
                        .setImpact(OptionImpact.HIGH)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .build())
                .build());

        groups.add(OptionGroup.createBuilder()
                .add(OptionImpl.createBuilder(ParticleMode.class, vanillaOpts)
                        .setName(new TextComponentTranslation("options.particles"))
                        .setTooltip(new TextComponentTranslation("sodium.options.particle_quality.tooltip"))
                        .setControl(opt -> new CyclingControl<>(opt, ParticleMode.class))
                        .setBinding((opts, value) -> opts.particleSetting = value.ordinal(), (opts) -> ParticleMode.fromOrdinal(opts.particleSetting))
                        .setImpact(OptionImpact.MEDIUM)
                        .build())
                .add(OptionImpl.createBuilder(SodiumGameOptions.LightingQuality.class, vanillaOpts)
                        .setName(new TextComponentTranslation("options.ao"))
                        .setTooltip(new TextComponentTranslation("sodium.options.smooth_lighting.tooltip"))
                        .setControl(option -> new CyclingControl<>(option, SodiumGameOptions.LightingQuality.class))
                        .setBinding((opts, value) -> opts.ambientOcclusion = value.ordinal(),
                                opts -> SodiumGameOptions.LightingQuality.values()[MathHelper.clamp(opts.ambientOcclusion, 0, 2)])
                        .setImpact(OptionImpact.MEDIUM)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setName(new TextComponentTranslation("sodium.options.entity_distance.name"))
                        .setTooltip(new TextComponentTranslation("sodium.options.entity_distance.tooltip"))
                        .setControl(option -> new SliderControl(option, 50, 500, 25, ControlValueFormatter.percentage()))
                        .setBinding((opts, value) -> opts.quality.entityDistanceScaling = value / 100.0F, opts -> Math.round(opts.quality.entityDistanceScaling * 100.0F))
                        .setImpact(OptionImpact.MEDIUM)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, vanillaOpts)
                        .setName(new TextComponentTranslation("options.entityShadows"))
                        .setTooltip(new TextComponentTranslation("sodium.options.entity_shadows.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.entityShadows = value, opts -> opts.entityShadows)
                        .setImpact(OptionImpact.LOW)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setName(new TextComponentTranslation("sodium.options.vignette.name"))
                        .setTooltip(new TextComponentTranslation("sodium.options.vignette.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.quality.enableVignette = value, opts -> opts.quality.enableVignette)
                        .setImpact(OptionImpact.LOW)
                        .build())
                .build());


        groups.add(OptionGroup.createBuilder()
                .add(OptionImpl.createBuilder(int.class, vanillaOpts)
                        .setName(new TextComponentTranslation("options.mipmapLevels"))
                        .setTooltip(new TextComponentTranslation("sodium.options.mipmap_levels.tooltip"))
                        .setControl(option -> new SliderControl(option, 0, 4, 1, ControlValueFormatter.multiplier()))
                        .setBinding((opts, value) -> opts.mipmapLevels = value, opts -> opts.mipmapLevels)
                        .setImpact(OptionImpact.MEDIUM)
                        .setFlags(OptionFlag.REQUIRES_ASSET_RELOAD)
                        .build())
                .build());


        return new OptionPage(new TextComponentTranslation("sodium.options.pages.quality"), ImmutableList.copyOf(groups));
    }

    public static OptionPage advanced() {
        List<OptionGroup> groups = new ArrayList<>();

        groups.add(OptionGroup.createBuilder()
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setName(new TextComponentTranslation("sodium.options.use_chunk_multidraw.name"))
                        .setTooltip(new TextComponentTranslation("sodium.options.use_chunk_multidraw.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.advanced.useChunkMultidraw = value, opts -> opts.advanced.useChunkMultidraw)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setImpact(OptionImpact.EXTREME)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setName(new TextComponentTranslation("sodium.options.use_vertex_objects.name"))
                        .setTooltip(new TextComponentTranslation("sodium.options.use_vertex_objects.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.advanced.useVertexArrayObjects = value, opts -> opts.advanced.useVertexArrayObjects)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setImpact(OptionImpact.LOW)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setName(new TextComponentTranslation("sodium.options.use_compact_vertex_format.name"))
                        .setTooltip(new TextComponentTranslation("sodium.options.use_compact_vertex_format.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.advanced.useCompactVertexFormat = value, opts -> opts.advanced.useCompactVertexFormat)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setImpact(OptionImpact.MEDIUM)
                        .build())
                .build());

        groups.add(OptionGroup.createBuilder()
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setName(new TextComponentTranslation("sodium.options.use_block_face_culling.name"))
                        .setTooltip(new TextComponentTranslation("sodium.options.use_block_face_culling.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.advanced.useBlockFaceCulling = value, opts -> opts.advanced.useBlockFaceCulling)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setImpact(OptionImpact.MEDIUM)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setName(new TextComponentTranslation("sodium.options.use_fog_occlusion.name"))
                        .setTooltip(new TextComponentTranslation("sodium.options.use_fog_occlusion.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.advanced.useFogOcclusion = value, opts -> opts.advanced.useFogOcclusion)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setImpact(OptionImpact.MEDIUM)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setName(new TextComponentTranslation("sodium.options.use_entity_culling.name"))
                        .setTooltip(new TextComponentTranslation("sodium.options.use_entity_culling.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.advanced.useEntityCulling = value, opts -> opts.advanced.useEntityCulling)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setImpact(OptionImpact.MEDIUM)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setName(new TextComponentTranslation("sodium.options.use_particle_culling.name"))
                        .setTooltip(new TextComponentTranslation("sodium.options.use_particle_culling.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.LOW)
                        .setBinding((opts, value) -> opts.advanced.useParticleCulling = value, opts -> opts.advanced.useParticleCulling)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setName(new TextComponentTranslation("sodium.options.animate_only_visible_textures.name"))
                        .setTooltip(new TextComponentTranslation("sodium.options.animate_only_visible_textures.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.MEDIUM)
                        .setBinding((opts, value) -> opts.advanced.animateOnlyVisibleTextures = value, opts -> opts.advanced.animateOnlyVisibleTextures)
                        .build())
                .build());

        groups.add(OptionGroup.createBuilder()
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setName(new TextComponentTranslation("sodium.options.allow_direct_memory_access.name"))
                        .setTooltip(new TextComponentTranslation("sodium.options.allow_direct_memory_access.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.HIGH)
                        .setBinding((opts, value) -> opts.advanced.allowDirectMemoryAccess = value, opts -> opts.advanced.allowDirectMemoryAccess)
                        .build()
                )
                .build());

        return new OptionPage(new TextComponentTranslation("sodium.options.pages.advanced"), ImmutableList.copyOf(groups));
    }

    public static OptionPage performance() {
        List<OptionGroup> groups = new ArrayList<>();

        groups.add(OptionGroup.createBuilder()
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setName(new TextComponentTranslation("sodium.options.chunk_update_threads.name"))
                        .setTooltip(new TextComponentTranslation("sodium.options.chunk_update_threads.tooltip"))
                        .setControl(o -> new SliderControl(o, 0, Runtime.getRuntime().availableProcessors(), 1, ControlValueFormatter.quantityOrDisabled("sodium.options.threads.value", "sodium.options.default")))
                        .setImpact(OptionImpact.HIGH)
                        .setBinding((opts, value) -> opts.performance.chunkBuilderThreads = value, opts -> opts.performance.chunkBuilderThreads)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .build()
                )
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setName(new TextComponentTranslation("sodium.options.always_defer_chunk_updates.name"))
                        .setTooltip(new TextComponentTranslation("sodium.options.always_defer_chunk_updates.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.HIGH)
                        .setBinding((opts, value) -> opts.performance.alwaysDeferChunkUpdates = value, opts -> opts.performance.alwaysDeferChunkUpdates)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .build())
                .build());

        groups.add(OptionGroup.createBuilder()
                .add(liteOptToggle(Option.ASYNC_PARTICLES, "liteoptimizer.options.async_particles", OptionImpact.HIGH))
                .add(liteOptToggle(Option.FAST_FONT_RENDERER, "liteoptimizer.options.fast_font_renderer", OptionImpact.HIGH))
                .add(liteOptToggle(Option.CACHED_CLOUDS, "liteoptimizer.options.cached_clouds", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.ITEM_MODEL_VBOS, "liteoptimizer.options.item_model_vbos", OptionImpact.HIGH))
                .add(liteOptToggle(Option.BLOCK_ENTITY_RENDERING, "liteoptimizer.options.block_entity_rendering", OptionImpact.HIGH))
                .add(liteOptToggle(Option.SKIP_GL_ERROR_CHECK, "liteoptimizer.options.skip_gl_error_check", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.IDLE_CLIENT_TE_SLEEP, "liteoptimizer.options.idle_client_te_sleep", OptionImpact.HIGH))
                .add(liteOptToggle(Option.FAST_ANIMATE_TICK, "liteoptimizer.options.fast_animate_tick", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.FAST_ENTITY_MODELS, "liteoptimizer.options.fast_entity_models", OptionImpact.HIGH))
                .add(liteOptToggle(Option.CHUNK_SECTION_POOLING, "liteoptimizer.options.chunk_section_pooling", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.OCCLUSION_CULLING, "liteoptimizer.options.occlusion_culling", OptionImpact.HIGH))
                .add(liteOptToggle(Option.HUD_BATCHING, "liteoptimizer.options.hud_batching", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.FAST_WEATHER, "liteoptimizer.options.fast_weather", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.BATCHED_ENTITY_SHADOWS, "liteoptimizer.options.batched_entity_shadows", OptionImpact.HIGH))
                .add(liteOptToggle(Option.FAST_GUI_BATCHING, "liteoptimizer.options.fast_gui_batching", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.FAST_SOUND_CULL, "liteoptimizer.options.fast_sound_cull", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.ANIMATED_TEXTURES_VISIBLE_ONLY, "liteoptimizer.options.animated_textures_visible_only", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.FAST_SIGN_AND_TE_RENDER, "liteoptimizer.options.fast_sign_and_te_render", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.INSTANCED_ENTITY_MODELS, "liteoptimizer.options.instanced_entity_models", OptionImpact.HIGH))
                .add(liteOptToggle(Option.BATCHED_ITEMS_XPORBS, "liteoptimizer.options.batched_items_xporbs", OptionImpact.HIGH))
                .add(liteOptToggle(Option.PERSISTENT_RING_BUFFERS, "liteoptimizer.options.persistent_ring_buffers", OptionImpact.HIGH))
                .add(liteOptToggle(Option.SODIUM_INDEXED_TERRAIN, "liteoptimizer.options.sodium_indexed_terrain", OptionImpact.HIGH))
                .add(liteOptToggle(Option.EXTENDED_AZDO_INSTANCING, "liteoptimizer.options.extended_azdo_instancing", OptionImpact.HIGH))
                .add(liteOptToggle(Option.GPU_INSTANCED_PARTICLES, "liteoptimizer.options.gpu_instanced_particles", OptionImpact.HIGH))
                .build());

        return new OptionPage(new TextComponentTranslation("sodium.options.pages.performance"), ImmutableList.copyOf(groups));
    }

    public static OptionPage engine() {
        List<OptionGroup> groups = new ArrayList<>();

        groups.add(OptionGroup.createBuilder()
                .add(liteOptToggle(Option.SMOOTH_BOOT_THREADS, "liteoptimizer.options.smooth_boot_threads", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.DEFER_INITIAL_RELOAD, "liteoptimizer.options.defer_initial_reload", OptionImpact.HIGH))
                .add(liteOptToggle(Option.PARALLEL_TEXTURE_LOAD, "liteoptimizer.options.parallel_texture_load", OptionImpact.HIGH))
                .add(liteOptToggle(Option.PARALLEL_MIPMAPS, "liteoptimizer.options.parallel_mipmaps", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.PARALLEL_MODEL_LOAD, "liteoptimizer.options.parallel_model_load", OptionImpact.HIGH))
                .add(liteOptToggle(Option.PARALLEL_MODEL_BAKE, "liteoptimizer.options.parallel_model_bake", OptionImpact.HIGH))
                .add(liteOptToggle(Option.LAZY_SEARCH_TREE, "liteoptimizer.options.lazy_search_tree", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.RESOURCE_PACK_CACHE, "liteoptimizer.options.resource_pack_cache", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.FAST_RESOURCE_RELOAD, "liteoptimizer.options.fast_resource_reload", OptionImpact.HIGH))
                .add(liteOptToggle(Option.FAST_LANGUAGE_RELOAD, "liteoptimizer.options.fast_language_reload", OptionImpact.HIGH))
                .add(liteOptToggle(Option.FAST_MEDIA_DECODE, "liteoptimizer.options.fast_media_decode", OptionImpact.HIGH))
                .build());

        groups.add(OptionGroup.createBuilder()
                .add(liteOptToggle(Option.SERVER_WORLD_CLEANUP, "liteoptimizer.options.server_world_cleanup", OptionImpact.HIGH))
                .add(liteOptToggle(Option.GPU_RESOURCE_CLEANUP, "liteoptimizer.options.gpu_resource_cleanup", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.WORLDEDITCUI_LEAK_FIX, "liteoptimizer.options.worldeditcui_leak_fix", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.VOXELMAP_LEAK_FIX, "liteoptimizer.options.voxelmap_leak_fix", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.BAD_OPTIMIZATIONS, "liteoptimizer.options.bad_optimizations", OptionImpact.LOW))
                .add(liteOptToggle(Option.CHUNK_IO_OPTIMIZATION, "liteoptimizer.options.chunk_io_optimization", OptionImpact.HIGH))
                .add(liteOptToggle(Option.UNIFORM_NIBBLES, "liteoptimizer.options.uniform_nibbles", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.NBT_TAG_POOLING, "liteoptimizer.options.nbt_tag_pooling", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.COMPACT_BAKED_MODELS, "liteoptimizer.options.compact_baked_models", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.LAZY_CHUNK_ENTITIES, "liteoptimizer.options.lazy_chunk_entities", OptionImpact.HIGH))
                .add(liteOptToggle(Option.POOLED_PACKET_COMPRESSION, "liteoptimizer.options.pooled_packet_compression", OptionImpact.MEDIUM))
                .build());

        groups.add(OptionGroup.createBuilder()
                .add(liteOptToggle(Option.FAST_PATHFINDING, "liteoptimizer.options.fast_pathfinding", OptionImpact.HIGH))
                .add(liteOptToggle(Option.FAST_AI_TASKS, "liteoptimizer.options.fast_ai_tasks", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.FAST_GAMERULES, "liteoptimizer.options.fast_gamerules", OptionImpact.LOW))
                .add(liteOptToggle(Option.FAST_EXPLOSIONS, "liteoptimizer.options.fast_explosions", OptionImpact.HIGH))
                .add(liteOptToggle(Option.FAST_HOPPERS, "liteoptimizer.options.fast_hoppers", OptionImpact.HIGH))
                .add(liteOptToggle(Option.EQUIPMENT_CHANGE_CHECK, "liteoptimizer.options.equipment_change_check", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.CRAMMING_PREDICATE_CACHE, "liteoptimizer.options.cramming_predicate_cache", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.FALLING_BLOCK_MOVEMENT, "liteoptimizer.options.falling_block_movement", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.BLOCKPOS_GARBAGE, "liteoptimizer.options.blockpos_garbage", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.FAST_MOB_SPAWNING, "liteoptimizer.options.fast_mob_spawning", OptionImpact.HIGH))
                .add(liteOptToggle(Option.FAST_RANDOM_TICKS, "liteoptimizer.options.fast_random_ticks", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.HIGH_ENTITY_TICK, "liteoptimizer.options.high_entity_tick", OptionImpact.HIGH))
                .add(liteOptToggle(Option.FAST_REDSTONE, "liteoptimizer.options.fast_redstone", OptionImpact.HIGH))
                .add(liteOptToggle(Option.STARLIGHT, "liteoptimizer.options.starlight", OptionImpact.HIGH))
                .add(liteOptToggle(Option.FAST_WORLDGEN_FLUIDS, "liteoptimizer.options.fast_worldgen_fluids", OptionImpact.HIGH))
                .add(liteOptToggle(Option.FAST_PORTALS_PATHCACHE, "liteoptimizer.options.fast_portals_pathcache", OptionImpact.HIGH))
                .add(liteOptToggle(Option.FAST_CHUNK_TRACKING, "liteoptimizer.options.fast_chunk_tracking", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.FAST_CHUNK_LOOKUP, "liteoptimizer.options.fast_chunk_lookup", OptionImpact.HIGH))
                .add(liteOptToggle(Option.FAST_VILLAGES_WORLDGEN, "liteoptimizer.options.fast_villages_worldgen", OptionImpact.HIGH))
                .add(liteOptToggle(Option.FAST_RECIPE_LOOKUP, "liteoptimizer.options.fast_recipe_lookup", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.FAST_BITARRAY, "liteoptimizer.options.fast_bitarray", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.FAST_TILE_ENTITY_TICKS, "liteoptimizer.options.fast_tile_entity_ticks", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.FAST_WORLD_MICRO, "liteoptimizer.options.fast_world_micro", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.ASYNC_CHUNK_IO_READ, "liteoptimizer.options.async_chunk_io_read", OptionImpact.HIGH))
                .add(liteOptToggle(Option.SCHEDULED_TICK_BUCKETS, "liteoptimizer.options.scheduled_tick_buckets", OptionImpact.MEDIUM))
                .add(liteOptToggle(Option.FAST_WORLDGEN_AND_QUERIES, "liteoptimizer.options.fast_worldgen_and_queries", OptionImpact.MEDIUM))
                .build());

        return new OptionPage(new TextComponentTranslation("liteoptimizer.options.pages.engine"), ImmutableList.copyOf(groups));
    }

    private static OptionImpl<Void, Boolean> liteOptToggle(Option option, String keyPrefix, OptionImpact impact) {
        return OptionImpl.createBuilder(boolean.class, liteOpts)
                .setName(new TextComponentTranslation(keyPrefix + ".name"))
                .setTooltip(new TextComponentTranslation(keyPrefix + ".tooltip"))
                .setControl(TickBoxControl::new)
                .setImpact(impact)
                .setBinding((unused, value) -> Config.setEnabled(option, value), unused -> Config.isEnabled(option))
                .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                .build();
    }
}