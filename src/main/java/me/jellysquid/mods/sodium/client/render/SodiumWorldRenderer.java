package me.jellysquid.mods.sodium.client.render;

import dev.froyln.liteoptimizer.render.BannerCloth;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import me.jellysquid.mods.sodium.client.SodiumClientMod;
import me.jellysquid.mods.sodium.client.gl.compat.FogHelper;
import me.jellysquid.mods.sodium.client.gl.device.RenderDevice;
import me.jellysquid.mods.sodium.client.gui.SodiumGameOptions;
import me.jellysquid.mods.sodium.client.model.vertex.type.ChunkVertexType;
import me.jellysquid.mods.sodium.client.render.pipeline.BlockRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkRenderBackend;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkRenderManager;
import me.jellysquid.mods.sodium.client.render.chunk.backends.multidraw.MultidrawChunkRenderBackend;
import me.jellysquid.mods.sodium.client.render.chunk.backends.oneshot.ChunkRenderBackendFixedFunction;
import me.jellysquid.mods.sodium.client.render.chunk.backends.oneshot.ChunkRenderBackendOneshot;
import me.jellysquid.mods.sodium.client.render.chunk.format.sfp.SFPModelVertexType;
import me.jellysquid.mods.sodium.client.render.chunk.data.ChunkRenderData;
import me.jellysquid.mods.sodium.client.render.chunk.format.DefaultModelVertexFormats;
import me.jellysquid.mods.sodium.client.render.chunk.passes.BlockRenderPass;
import me.jellysquid.mods.sodium.client.render.chunk.passes.BlockRenderPassManager;
import me.jellysquid.mods.sodium.client.render.pipeline.context.ChunkRenderCacheShared;
import me.jellysquid.mods.sodium.client.util.math.FrustumExtended;
import me.jellysquid.mods.sodium.client.world.ChunkStatusListener;
import me.jellysquid.mods.sodium.client.world.ChunkStatusListenerManager;
import me.jellysquid.mods.sodium.common.util.ListUtil;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.DestroyBlockProgress;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.entity.Entity;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;

import java.util.Map;
import java.util.Set;

/**
 * Provides an extension to vanilla's {@link net.minecraft.client.renderer.RenderGlobal}.
 */
public class SodiumWorldRenderer implements ChunkStatusListener {
    private static SodiumWorldRenderer instance;

    private final Minecraft client;

    private WorldClient world;
    private int renderDistance;

    private double lastCameraX, lastCameraY, lastCameraZ;
    private double lastCameraPitch, lastCameraYaw;
    private float lastFogDistance;

    private boolean useEntityCulling;

    private final LongSet loadedChunkPositions = new LongOpenHashSet();
    private final Set<TileEntity> globalBlockEntities = new ObjectOpenHashSet<>();

    private Frustum frustum;
    private ChunkRenderManager<?> chunkRenderManager;
    private BlockRenderPassManager renderPassManager;
    private ChunkRenderBackend<?> chunkRenderBackend;

    /**
     * Instantiates Sodium's world renderer. This should be called at the time of the world renderer initialization.
     */
    public static SodiumWorldRenderer create() {
        if (instance == null) {
            instance = new SodiumWorldRenderer(Minecraft.getMinecraft());
        }

        return instance;
    }

    /**
     * @throws IllegalStateException If the renderer has not yet been created
     * @return The current instance of this type
     */
    @Deprecated
    public static SodiumWorldRenderer getInstance() {
        if (instance == null) {
            throw new IllegalStateException("Renderer not initialized");
        }

        return instance;
    }

    /**
     * @return The current instance of the Sodium terrain renderer, or null if the renderer is not active
     */
    public static SodiumWorldRenderer getInstanceNullable() {
        return instance;
    }

    private SodiumWorldRenderer(Minecraft client) {
        this.client = client;
    }

    public void setWorld(WorldClient world) {
        // Check that the world is actually changing
        if (this.world == world) {
            return;
        }

        // If we have a world is already loaded, unload the renderer
        if (this.world != null) {
            this.unloadWorld();
        }

        // If we're loading a new world, load the renderer
        if (world != null) {
            this.loadWorld(world);
        }
    }

    private void loadWorld(WorldClient world) {
        ChunkRenderCacheShared.createRenderContext(world);
        this.world = world;
        try {
            this.initRenderer();
            ((ChunkStatusListenerManager) world.getChunkProvider()).setListener(this);
        } catch (RuntimeException | Error failure) {
            try {
                this.unloadWorld();
            } catch (RuntimeException | Error cleanup) {
                if (failure != cleanup) failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private void unloadWorld() {
        try {
            // A failing mod callback must not prevent the remaining owners from releasing the world.
            runCleanup(
                    () -> {
                        Object provider = this.world.getChunkProvider();
                        if (provider instanceof ChunkStatusListenerManager) {
                            ((ChunkStatusListenerManager) provider).setListener(null);
                        }
                    },
                    () -> ChunkRenderCacheShared.destroyRenderContext(this.world),
                    this::releaseRenderer);
        } finally {
            this.loadedChunkPositions.clear();
            this.frustum = null;
            this.world = null;
        }
    }

    private static void runCleanup(Runnable... steps) {
        Throwable first = null;
        for (Runnable step : steps) {
            try {
                step.run();
            } catch (RuntimeException | Error failure) {
                if (first == null) first = failure;
                else if (first != failure) first.addSuppressed(failure);
            }
        }
        if (first instanceof Error) throw (Error) first;
        if (first != null) throw (RuntimeException) first;
    }

    /**
     * @return The number of chunk renders which are visible in the current camera's frustum
     */
    public int getVisibleChunkCount() {
        return this.chunkRenderManager.getVisibleChunkCount();
    }

    /**
     * Notifies the chunk renderer that the graph scene has changed and should be re-computed.
     */
    public void scheduleTerrainUpdate() {
        // BUG: seems to be called before init
        if (this.chunkRenderManager != null) {
            this.chunkRenderManager.markDirty();
        }
    }

    /**
     * @return True if no chunks are pending rebuilds
     */
    public boolean isTerrainRenderComplete() {
        return this.chunkRenderManager.isBuildComplete();
    }

    // We'll keep it to have compatibility with Oculus' older versions
    public static boolean hasChanges = false;
    
    /**
     * Called prior to any chunk rendering in order to update necessary state.
     * Keep this as the sole {@code updateChunks} method: external mixins (e.g. Kobby) target
     * {@code method = "updateChunks"} without a descriptor under Mixin 0.7.5.
     */
    public void updateChunks(ICamera camera, float ticks, boolean hasForcedFrustum, int frame, boolean spectator) {
        this.frustum = camera instanceof Frustum ? (Frustum) camera : null;
        FrustumExtended frustumExtended = camera instanceof FrustumExtended
                ? (FrustumExtended) camera
                : (minX, minY, minZ, maxX, maxY, maxZ) -> camera.isBoundingBoxInFrustum(
                        new AxisAlignedBB(minX, minY, minZ, maxX, maxY, maxZ));

        this.useEntityCulling = SodiumClientMod.options().advanced.useEntityCulling;

        if (this.client.gameSettings.renderDistanceChunks != this.renderDistance) {
            this.reload();
        }

        Profiler profiler = this.client.profiler;
        profiler.startSection("camera_setup");

        Entity viewEntity = this.client.getRenderViewEntity();

        if (viewEntity == null) {
            throw new IllegalStateException("Client instance has no active render entity");
        }

        double x = viewEntity.lastTickPosX + (viewEntity.posX - viewEntity.lastTickPosX) * ticks;
        double y = viewEntity.lastTickPosY + (viewEntity.posY - viewEntity.lastTickPosY) * ticks + (double) viewEntity.getEyeHeight();
        double z = viewEntity.lastTickPosZ + (viewEntity.posZ - viewEntity.lastTickPosZ) * ticks;

        this.chunkRenderManager.setCameraPosition(x, y, z);

        float fogDistance = FogHelper.getFogCutoff();

        boolean dirty = x != this.lastCameraX || y != this.lastCameraY ||
                z != this.lastCameraZ || (double) viewEntity.rotationPitch != this.lastCameraPitch ||
                (double) viewEntity.rotationYaw != this.lastCameraYaw || fogDistance != this.lastFogDistance;

        if (dirty) {
            this.chunkRenderManager.markDirty();
        }

        this.lastCameraX = x;
        this.lastCameraY = y;
        this.lastCameraZ = z;
        this.lastCameraPitch = viewEntity.rotationPitch;
        this.lastCameraYaw = viewEntity.rotationYaw;
        this.lastFogDistance = fogDistance;

        profiler.endStartSection("chunk_update");

        this.chunkRenderManager.updateChunks();

        if (!hasForcedFrustum && this.chunkRenderManager.isDirty()) {
            profiler.endStartSection("chunk_graph_rebuild");

            this.chunkRenderManager.update(ticks, frustumExtended, frame, spectator);
        }

        profiler.endStartSection("visible_chunk_tick");

        this.chunkRenderManager.tickVisibleRenders();

        profiler.endSection();

        Entity.setRenderDistanceWeight(MathHelper.clamp((double) this.client.gameSettings.renderDistanceChunks / 8.0D, 1.0D, 2.5D) * SodiumClientMod.options().quality.entityDistanceScaling);
    }

    /**
     * Performs a render pass for the given {@link BlockRenderLayer} and draws all visible chunks for it.
     */
    public void drawChunkLayer(BlockRenderLayer renderLayer, double x, double y, double z) {
        BlockRenderPass pass = this.renderPassManager.getRenderPassForLayer(renderLayer);
        // TODO startDrawing/endDrawing are handled by 1.12 already
        //pass.startDrawing();

        this.chunkRenderManager.renderLayer(pass, x, y, z);

        //pass.endDrawing();

        GlStateManager.resetColor();
    }

    /**
     * Draws uploaded terrain selected by the light camera using the caller's shader and matrices.
     * The origin is the same world position used by the main pass.
     */
    public static int drawShadowTerrain(BlockRenderLayer layer, ICamera lightCamera, double x, double y, double z) {
        SodiumWorldRenderer renderer = getInstanceNullable();
        if (renderer == null || renderer.chunkRenderManager == null
                || !(renderer.chunkRenderBackend instanceof ChunkRenderBackendFixedFunction)) {
            return 0;
        }
        BlockRenderPass pass = renderer.renderPassManager.getRenderPassForLayer(layer);
        RenderDevice.enterManagedCode();
        try {
            return renderer.chunkRenderManager.renderShadowLayer(pass, lightCamera, x, y, z);
        } finally {
            RenderDevice.exitManagedCode();
        }
    }

    public static final int SHADER_BRIDGE_VERSION = 2;

    private static int separateAmbientOcclusionLayers;

    private static int unshadedLayers;

    private static Map<IBlockState, Integer> shaderBlockAliases;

    private static Map<IBlockState, BlockRenderLayer> shaderLayerOverrides;

    private static long shaderLayoutEpoch;

    public static int getShaderBridgeVersion() {
        return SHADER_BRIDGE_VERSION;
    }

    public static boolean supportsShaderFeature(String feature) {
        return "LAYER_OVERRIDES".equals(feature)
                || "TRUE_TANGENT".equals(feature)
                || "LAYOUT_EPOCH".equals(feature)
                || "SHADOW_TERRAIN".equals(feature);
    }

    public static void setShaderLightingLayers(int separateAo, int unshaded) {
        setShaderTerrainV2(separateAo, unshaded, shaderBlockAliases, shaderLayerOverrides);
    }

    public static void setShaderTerrain(int separateAo, int unshaded,
                                        Map<IBlockState, Integer> aliases) {
        setShaderTerrainV2(separateAo, unshaded, aliases, null);
    }

    private static <V> boolean sameShaderStateMap(Map<IBlockState, V> snapshot, Map<IBlockState, V> requested) {
        if (snapshot == requested) return true;
        if (snapshot == null || requested == null || snapshot.size() != requested.size()) return false;

        for (Map.Entry<IBlockState, V> entry : requested.entrySet()) {
            IBlockState state = entry.getKey();
            if (!snapshot.containsKey(state) || !java.util.Objects.equals(snapshot.get(state), entry.getValue())) {
                return false;
            }
        }
        return true;
    }

    public static void setShaderTerrainV2(int separateAo, int unshaded,
                                          Map<IBlockState, Integer> aliases,
                                          Map<IBlockState, BlockRenderLayer> layerOverrides) {
        if (separateAmbientOcclusionLayers == separateAo && unshadedLayers == unshaded
                && sameShaderStateMap(shaderBlockAliases, aliases)
                && sameShaderStateMap(shaderLayerOverrides,
                        layerOverrides != null && layerOverrides.isEmpty() ? null : layerOverrides)) {
            return;
        }

        Map<IBlockState, Integer> previousAliases = shaderBlockAliases;
        Map<IBlockState, BlockRenderLayer> previousLayers = shaderLayerOverrides;
        Map<IBlockState, Integer> frozenAliases = aliases == null ? null
                : java.util.Collections.unmodifiableMap(new java.util.IdentityHashMap<>(aliases));
        Map<IBlockState, BlockRenderLayer> frozenLayers = (layerOverrides == null || layerOverrides.isEmpty()) ? null
                : java.util.Collections.unmodifiableMap(new java.util.IdentityHashMap<>(layerOverrides));
        shaderBlockAliases = frozenAliases;
        shaderLayerOverrides = frozenLayers;
        shaderLayoutEpoch++;
        BlockRenderer.setShaderLightingLayers(separateAo, unshaded);
        SodiumWorldRenderer renderer = getInstanceNullable();
        if (renderer != null) {
            RenderDevice.enterManagedCode();
            try {
                renderer.reload();
            } catch (RuntimeException e) {
                shaderBlockAliases = previousAliases;
                shaderLayerOverrides = previousLayers;
                shaderLayoutEpoch++;
                BlockRenderer.setShaderLightingLayers(separateAmbientOcclusionLayers, unshadedLayers);
                renderer.reload();
                throw e;
            } finally {
                RenderDevice.exitManagedCode();
            }
        }
        separateAmbientOcclusionLayers = separateAo;
        unshadedLayers = unshaded;
    }

    public void reload() {
        if (this.world == null) {
            return;
        }

        try {
            this.initRenderer();
        } catch (RuntimeException | Error failure) {
            // Shader fallback can retry with the same world and loaded chunk positions.
            try {
                this.releaseRenderer();
            } catch (RuntimeException | Error cleanup) {
                if (failure != cleanup) failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private void releaseRenderer() {
        try {
            runCleanup(
                    () -> { if (this.chunkRenderManager != null) this.chunkRenderManager.destroy(); },
                    () -> { if (this.chunkRenderBackend != null) this.chunkRenderBackend.delete(); });
        } finally {
            this.chunkRenderManager = null;
            this.chunkRenderBackend = null;
            this.globalBlockEntities.clear();
        }
    }

    private void initRenderer() {
        this.releaseRenderer();

        RenderDevice device = RenderDevice.INSTANCE;

        this.renderDistance = this.client.gameSettings.renderDistanceChunks;

        SodiumGameOptions opts = SodiumClientMod.options();

        this.renderPassManager = BlockRenderPassManager.createDefaultMappings();

        final ChunkVertexType vertexFormat;

        if (isShaderTerrainActive()) {
            vertexFormat = new SFPModelVertexType(shaderBlockAliases, shaderLayerOverrides, shaderLayoutEpoch);
        } else if (opts.advanced.useCompactVertexFormat) {
            vertexFormat = DefaultModelVertexFormats.MODEL_VERTEX_HFP;
        } else {
            vertexFormat = DefaultModelVertexFormats.MODEL_VERTEX_SFP;
        }

        this.chunkRenderBackend = createChunkRenderBackend(device, opts, vertexFormat);
        this.chunkRenderBackend.createShaders(device);

        this.chunkRenderManager = new ChunkRenderManager<>(this, this.chunkRenderBackend, this.renderPassManager, this.world, this.renderDistance);
        this.chunkRenderManager.restoreChunks(this.loadedChunkPositions);
    }

    private static boolean isShaderTerrainActive() {
        return shaderBlockAliases != null || shaderLayerOverrides != null
                || separateAmbientOcclusionLayers != 0 || unshadedLayers != 0;
    }

    private static ChunkRenderBackend<?> createChunkRenderBackend(RenderDevice device,
                                                                  SodiumGameOptions options,
                                                                  ChunkVertexType vertexFormat) {
        boolean disableBlacklist = SodiumClientMod.options().advanced.ignoreDriverBlacklist;

        if (isShaderTerrainActive()) {
            return new ChunkRenderBackendFixedFunction(vertexFormat);
        }
        if (options.advanced.useChunkMultidraw && MultidrawChunkRenderBackend.isSupported(disableBlacklist)) {
            return new MultidrawChunkRenderBackend(device, vertexFormat);
        } else if (vertexFormat instanceof SFPModelVertexType) {
            // LiteOptimizer: vanilla's pipeline for vanilla's vertex layout — pixel parity
            return new ChunkRenderBackendFixedFunction(vertexFormat);
        } else {
            return new ChunkRenderBackendOneshot(vertexFormat);
        }
    }

    private boolean checkBEVisibility(TileEntity entity) {
        // vanilla has no per-TE render box: the dispatcher's distance test is the only culling it does
        return true;
    }

    private void renderTE(TileEntity tileEntity, int pass, float partialTicks, int damageProgress) {
        if (!checkBEVisibility(tileEntity))
            return;

        try {
            TileEntityRendererDispatcher.instance.render(tileEntity, partialTicks, damageProgress);
        } catch(RuntimeException e) {
            if(tileEntity.isInvalid()) {
                SodiumClientMod.logger().error("Suppressing crash from invalid tile entity", e);
            } else {
                throw e;
            }
        }
    }

    private void preRenderDamagedBlocks() {
        GlStateManager.tryBlendFuncSeparate(GlStateManager.SourceFactor.DST_COLOR, GlStateManager.DestFactor.SRC_COLOR, GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ZERO);
        GlStateManager.enableBlend();
        GlStateManager.color(1.0F, 1.0F, 1.0F, 0.5F);
        GlStateManager.doPolygonOffset(-1.0F, -10.0F);
        GlStateManager.enablePolygonOffset();
        GlStateManager.alphaFunc(516, 0.1F);
        GlStateManager.enableAlpha();
        GlStateManager.pushMatrix();
    }

    private void postRenderDamagedBlocks() {
        GlStateManager.disableAlpha();
        GlStateManager.doPolygonOffset(0.0F, 0.0F);
        GlStateManager.disablePolygonOffset();
        GlStateManager.enableAlpha();
        GlStateManager.depthMask(true);
        GlStateManager.popMatrix();
    }

    public void renderTileEntities(float partialTicks, Map<Integer, DestroyBlockProgress> damagedBlocks) {
        int pass = -1; // vanilla: TileEntityRendererDispatcher.render(te, partialTicks, -1)
        boolean azdoTe = dev.froyln.liteoptimizer.config.Config.isActive(dev.froyln.liteoptimizer.config.Option.EXTENDED_AZDO_INSTANCING);
        boolean instModels = azdoTe && dev.froyln.liteoptimizer.config.Config.isActive(dev.froyln.liteoptimizer.config.Option.INSTANCED_ENTITY_MODELS);
        if (azdoTe) {
            if (instModels) {
                dev.froyln.liteoptimizer.render.instanced.InstancedEntityRenderer.beginTileEntities();
            }
            dev.froyln.liteoptimizer.render.instanced.BeaconBeamBatcher.beginPass();
        }
        try {
            for (TileEntity tileEntity : this.chunkRenderManager.getVisibleBlockEntities()) {
                renderTE(tileEntity, pass, partialTicks, -1);
            }

            BannerCloth.draw(this.chunkRenderManager.getVisibleBanners(), partialTicks);
            for (TileEntity tileEntity : this.globalBlockEntities) {
                renderTE(tileEntity, pass, partialTicks, -1);
            }
        } finally {
            if (azdoTe) {
                if (instModels) {
                    dev.froyln.liteoptimizer.render.instanced.InstancedEntityRenderer.endTileEntities();
                }
                dev.froyln.liteoptimizer.render.instanced.BeaconBeamBatcher.flush();
            }
        }

        this.preRenderDamagedBlocks();
        for (DestroyBlockProgress destroyProgress : damagedBlocks.values()) {
            BlockPos pos = destroyProgress.getPosition();

            if (this.world.getBlockState(pos).getBlock().hasTileEntity()) {
                TileEntity tileEntity = this.world.getTileEntity(pos);

                if (tileEntity instanceof TileEntityChest) {
                    TileEntityChest chest = (TileEntityChest) tileEntity;

                    if (chest.adjacentChestXNeg != null) {
                        pos = pos.offset(EnumFacing.WEST);
                        tileEntity = this.world.getTileEntity(pos);
                    } else if (chest.adjacentChestZNeg != null) {
                        pos = pos.offset(EnumFacing.NORTH);
                        tileEntity = this.world.getTileEntity(pos);
                    }
                }

                IBlockState state = this.world.getBlockState(pos);
                if (tileEntity != null && state.hasCustomBreakingProgress()) {
                    renderTE(tileEntity, pass, partialTicks, destroyProgress.getPartialBlockDamage());
                }
            }
        }
        this.postRenderDamagedBlocks();
    }

    @Override
    public void onChunkAdded(int x, int z) {
        this.loadedChunkPositions.add(ChunkPos.asLong(x, z));
        this.chunkRenderManager.onChunkAdded(x, z);
    }

    @Override
    public void onChunkRemoved(int x, int z) {
        this.loadedChunkPositions.remove(ChunkPos.asLong(x, z));
        this.chunkRenderManager.onChunkRemoved(x, z);
    }

    public void onChunkRenderUpdated(int x, int y, int z, ChunkRenderData meshBefore, ChunkRenderData meshAfter) {
        ListUtil.updateList(this.globalBlockEntities, meshBefore.getGlobalBlockEntities(), meshAfter.getGlobalBlockEntities());
        
        this.chunkRenderManager.onChunkRenderUpdates(x, y, z, meshAfter);
    }

    private static boolean isInfiniteExtentsBox(AxisAlignedBB box) {
        return Double.isInfinite(box.minX) || Double.isInfinite(box.minY) || Double.isInfinite(box.minZ)
            || Double.isInfinite(box.maxX) || Double.isInfinite(box.maxY) || Double.isInfinite(box.maxZ);
    }

    /**
     * Returns whether or not the entity intersects with any visible chunks in the graph.
     * @return True if the entity is visible, otherwise false
     */
    public boolean isEntityVisible(Entity entity) {
        if (!this.useEntityCulling || this.chunkRenderManager == null) {
            return true;
        }

        AxisAlignedBB box = entity.getRenderBoundingBox();

        // Entities outside the valid world height will never map to a rendered chunk
        // Always render these entities or they'll be culled incorrectly!
        if (box.maxY < 0.5D || box.minY > 255.5D) {
            return true;
        }

        if (isInfiniteExtentsBox(box)) {
            return true;
        }

        // Ensure entities with outlines or nametags are always visible
        if (entity.isGlowing() || entity.getAlwaysRenderNameTagForRender()) {
            return true;
        }

        int minX = MathHelper.floor(box.minX - 0.5D) >> 4;
        int minY = MathHelper.floor(box.minY - 0.5D) >> 4;
        int minZ = MathHelper.floor(box.minZ - 0.5D) >> 4;

        int maxX = MathHelper.floor(box.maxX + 0.5D) >> 4;
        int maxY = MathHelper.floor(box.maxY + 0.5D) >> 4;
        int maxZ = MathHelper.floor(box.maxZ + 0.5D) >> 4;

        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = minY; y <= maxY; y++) {
                    if (this.chunkRenderManager.isChunkVisible(x, y, z)) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    /**
     * @return The frustum of the current player's camera used to cull chunks
     */
    public Frustum getFrustum() {
        return this.frustum;
    }

    public java.util.List<String> debugRenderList() {
        return this.chunkRenderManager == null ? java.util.Collections.emptyList() : this.chunkRenderManager.debugRenderList();
    }

    /**
     * @return True if the chunk section is visible in the graph built this frame, or the manager
     * is not yet initialized (fails open: an uninitialized graph must never cause a false cull).
     */
    public boolean isChunkVisible(int x, int y, int z) {
        return this.chunkRenderManager == null || this.chunkRenderManager.isChunkVisible(x, y, z);
    }

    public boolean isEntitySectionVisible(int x, int y, int z) {
        return this.chunkRenderManager == null || this.chunkRenderManager.isEntitySectionVisible(x, y, z);
    }

    public String getChunksDebugString() {
        // C: visible/total
        return String.format("C: %s/%s Q: %s+%si ", this.chunkRenderManager.getVisibleChunkCount(), this.chunkRenderManager.getTotalSections(), this.chunkRenderManager.getRebuildQueueSize(), this.chunkRenderManager.getImportantRebuildQueueSize());
    }

    /**
     * Schedules chunk rebuilds for all chunks in the specified block region.
     */
    public void scheduleRebuildForBlockArea(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, boolean important) {
        this.scheduleRebuildForChunks(minX >> 4, minY >> 4, minZ >> 4, maxX >> 4, maxY >> 4, maxZ >> 4, important);
    }

    /**
     * Schedules chunk rebuilds for all chunks in the specified chunk region.
     */
    public void scheduleRebuildForChunks(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, boolean important) {
        for (int chunkX = minX; chunkX <= maxX; chunkX++) {
            for (int chunkY = minY; chunkY <= maxY; chunkY++) {
                for (int chunkZ = minZ; chunkZ <= maxZ; chunkZ++) {
                    this.scheduleRebuildForChunk(chunkX, chunkY, chunkZ, important);
                }
            }
        }
    }

    /**
     * Schedules a chunk rebuild for the render belonging to the given chunk section position.
     */
    public void scheduleRebuildForChunk(int x, int y, int z, boolean important) {
        this.chunkRenderManager.scheduleRebuild(x, y, z, important);
    }

    public ChunkRenderBackend<?> getChunkRenderer() {
        return this.chunkRenderBackend;
    }
}
