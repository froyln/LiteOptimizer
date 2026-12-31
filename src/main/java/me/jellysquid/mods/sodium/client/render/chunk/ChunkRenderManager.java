package me.jellysquid.mods.sodium.client.render.chunk;

import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.config.Option;
import dev.froyln.liteoptimizer.render.BlockEntityMesh;
import dev.froyln.liteoptimizer.render.TweakerooCompat;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongCollection;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.objects.ObjectArrayFIFOQueue;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectList;
import me.jellysquid.mods.sodium.client.SodiumClientMod;
import me.jellysquid.mods.sodium.client.gl.compat.FogHelper;
import me.jellysquid.mods.sodium.client.gl.device.CommandList;
import me.jellysquid.mods.sodium.client.gl.device.RenderDevice;
import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.backends.multidraw.MultidrawChunkRenderBackend;
import me.jellysquid.mods.sodium.client.render.chunk.compile.ChunkBuilder;
import me.jellysquid.mods.sodium.client.render.chunk.cull.ChunkCuller;
import me.jellysquid.mods.sodium.client.render.chunk.cull.ChunkFaceFlags;
import me.jellysquid.mods.sodium.client.render.chunk.cull.graph.ChunkGraphCuller;
import me.jellysquid.mods.sodium.client.render.chunk.data.ChunkRenderBounds;
import me.jellysquid.mods.sodium.client.render.chunk.data.ChunkRenderData;
import me.jellysquid.mods.sodium.client.render.chunk.lists.ChunkRenderList;
import me.jellysquid.mods.sodium.client.render.chunk.lists.ChunkRenderListIterator;
import me.jellysquid.mods.sodium.client.render.chunk.passes.BlockRenderPass;
import me.jellysquid.mods.sodium.client.render.chunk.passes.BlockRenderPassManager;
import me.jellysquid.mods.sodium.client.util.math.FrustumExtended;
import me.jellysquid.mods.sodium.client.util.math.MathChunkPos;
import me.jellysquid.mods.sodium.client.world.ChunkStatusListener;
import me.jellysquid.mods.sodium.common.util.DirectionUtil;
import me.jellysquid.mods.sodium.common.util.IdTable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBanner;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import java.util.Collection;

public class ChunkRenderManager<T extends ChunkGraphicsState> implements ChunkStatusListener {
    /**
     * The maximum distance a chunk can be from the player's camera in order to be eligible for blocking updates.
     */
    private static final double NEARBY_CHUNK_DISTANCE = Math.pow(48, 2.0);

    /** Render-thread time per frame for submitting deferred rebuilds; at least one is always submitted. */
    private static final long DEFERRED_SCHEDULE_BUDGET_NS = 4_000_000L;

    /**
     * The minimum distance the culling plane can be from the player's camera. This helps to prevent mathematical
     * errors that occur when the fog distance is less than 8 blocks in width, such as when using a blindness potion.
     */
    private static final float FOG_PLANE_MIN_DISTANCE = (float) Math.pow(8.0f, 2.0);

    /**
     * The distance past the fog's far plane at which to begin culling. Distance calculations use the center of each
     * chunk from the camera's position, and as such, special care is needed to ensure that the culling plane is pushed
     * back far enough. I'm sure there's a mathematical formula that should be used here in place of the constant,
     * but this value works fine in testing.
     */
    private static final float FOG_PLANE_OFFSET = 12.0f;

    private final ChunkBuilder<T> builder;
    private final ChunkRenderBackend<T> backend;

    private final Thread renderThread = Thread.currentThread();

    private final Long2ObjectOpenHashMap<ChunkRenderColumn<T>> columns = new Long2ObjectOpenHashMap<>();
    private final IdTable<ChunkRenderContainer<T>> renders = new IdTable<>(16384);

    private final ObjectArrayFIFOQueue<ChunkRenderContainer<T>> importantRebuildQueue = new ObjectArrayFIFOQueue<>();
    private final ObjectArrayFIFOQueue<ChunkRenderContainer<T>> rebuildQueue = new ObjectArrayFIFOQueue<>();
    private final ObjectArrayFIFOQueue<ChunkRenderContainer<T>> sortQueue = new ObjectArrayFIFOQueue<>();
    private final ObjectArrayFIFOQueue<ChunkRenderContainer<T>> unloadQueue = new ObjectArrayFIFOQueue<>();

    @SuppressWarnings("unchecked")
    private final ChunkRenderList<T>[] chunkRenderLists = new ChunkRenderList[BlockRenderPass.COUNT];
    private ChunkRenderList<T> shadowRenderList;
    private final ObjectList<ChunkRenderContainer<T>> tickableChunks = new ObjectArrayList<>();

    private final ObjectList<TileEntityBanner> visibleBanners = new ObjectArrayList<>();

    public Collection<TileEntityBanner> getVisibleBanners() {
        return visibleBanners;
    }

    private final ObjectList<TileEntity> visibleBlockEntities = new ObjectArrayList<>();
    private final ObjectArrayList<ChunkRenderContainer<T>> translucentRenders = new ObjectArrayList<>();

    private final SodiumWorldRenderer renderer;
    private final WorldClient world;

    private final ChunkCuller culler;
    private final boolean useBlockFaceCulling;

    private float cameraX, cameraY, cameraZ;
    private boolean dirty;

    private final boolean translucencySorting;

    private int visibleChunkCount;

    private boolean useFogCulling;
    private double fogRenderCutoff;

    private final int translucencyBlockRenderDistance;
    
    private boolean alwaysDeferChunkUpdates;

    private static final int HIDDEN_BUILDS_PER_FRAME = 4;
    private static final int HIDDEN_SCAN_PER_FRAME = 512;
    private int hiddenScanPos;

    public ChunkRenderManager(SodiumWorldRenderer renderer, ChunkRenderBackend<T> backend, BlockRenderPassManager renderPassManager, WorldClient world, int renderDistance) {
        this.backend = backend;
        this.renderer = renderer;
        this.world = world;

        this.builder = new ChunkBuilder<>(backend.getVertexType(), this.backend);

        this.dirty = true;

        for (int i = 0; i < this.chunkRenderLists.length; i++) {
            this.chunkRenderLists[i] = new ChunkRenderList<>();
        }

        this.culler = new ChunkGraphCuller(world, renderDistance);
        this.translucencySorting = SodiumClientMod.options().advanced.translucencySorting;
        // LiteOptimizer: vanilla re-sorts every translucent section in view when the camera moved a
        // block (15 per frame until done) — no 96-block cap, or far sections keep a stale order
        this.translucencyBlockRenderDistance = Integer.MAX_VALUE;

        this.useBlockFaceCulling = BlockEntityMesh.ENABLED || SodiumClientMod.options().advanced.useBlockFaceCulling;

        // Start workers only after all other constructor steps have succeeded.
        this.builder.init(world, renderPassManager);
    }

    public void update(float ticks, FrustumExtended frustum, int frame, boolean spectator) {
        this.reset();
        this.unloadPending();

        this.setup(ticks);
        this.iterateChunks(frustum, frame, spectator);

        this.dirty = false;
    }

    private void setup(float ticks) {
        Vec3d pos = this.builder.getCameraPosition();
        this.cameraX = (float) pos.x;
        this.cameraY = (float) pos.y;
        this.cameraZ = (float) pos.z;

        this.useFogCulling = false;
        this.alwaysDeferChunkUpdates = SodiumClientMod.options().performance.alwaysDeferChunkUpdates;

        if (SodiumClientMod.options().advanced.useFogOcclusion) {
            float cutoff = FogHelper.getFogCutoff();

            if (cutoff != 0.0f) {
                float dist = cutoff + FOG_PLANE_OFFSET;
                this.useFogCulling = true;
                this.fogRenderCutoff = Math.max(FOG_PLANE_MIN_DISTANCE, dist * dist);
            }
        }
    }

    private void iterateChunks(FrustumExtended frustum, int frame, boolean spectator) {
        // Schedule new translucency sorting tasks if the camera has moved
        if(this.translucencySorting) {
            if (Config.isActive(Option.SODIUM_INDEXED_TERRAIN)) {
                for (int i = 0, n = this.translucentRenders.size(); i < n; i++) {
                    ChunkRenderContainer<T> render = this.translucentRenders.get(i);
                    if (render.getData().isEmpty()) {
                        continue;
                    }
                    if (!render.needsRebuild() && render.canRebuild()
                            && render.shouldScheduleTranslucentSort(this.cameraX, this.cameraY, this.cameraZ)
                            && render.getSquaredDistance(this.cameraX, this.cameraY, this.cameraZ) < this.translucencyBlockRenderDistance) {
                        render.scheduleSort(false);
                        render.markTranslucentSorted(this.cameraX, this.cameraY, this.cameraZ);
                    }
                }
            } else {
                this.checkTranslucencyCameraMoved();
                if(this.hasCameraMovedTranslucent) {
                    for(Object o : this.renders.getElements()) {
                        if(o == null)
                            continue;
                        ChunkRenderContainer<T> render = (ChunkRenderContainer<T>)o;
                        if(render.getData().isEmpty())
                            continue;
                        if(!render.needsRebuild() && render.canRebuild() && render.shouldRebuildForTranslucents() && render.getSquaredDistance(cameraX, cameraY, cameraZ) < translucencyBlockRenderDistance) {
                            // put it at the end of the queue, after any "real" rebuild tasks
                            render.scheduleSort(false);
                        }
                    }
                }
            }
        }

        IntList list = this.culler.computeVisible(this.builder.getCameraPosition(), frustum, frame, spectator);
        IntIterator it = list.iterator();

        while (it.hasNext()) {
            ChunkRenderContainer<T> render = this.renders.get(it.nextInt());

            this.addChunk(render);
        }
    }

    private float lastCameraTranslucentX, lastCameraTranslucentY, lastCameraTranslucentZ;
    private boolean hasCameraMovedTranslucent;

    private void checkTranslucencyCameraMoved() {
        float dx = (cameraX - lastCameraTranslucentX);
        float dy = (cameraY - lastCameraTranslucentY);
        float dz = (cameraZ - lastCameraTranslucentZ);
        if((dx * dx + dy * dy + dz * dz) > 1.0) {
            lastCameraTranslucentX = cameraX;
            lastCameraTranslucentY = cameraY;
            lastCameraTranslucentZ = cameraZ;
            hasCameraMovedTranslucent = true;
        } else
            hasCameraMovedTranslucent = false;
    }

    private void addChunk(ChunkRenderContainer<T> render) {
        if (render.needsRebuild() && render.canRebuild()) {
            if (!this.alwaysDeferChunkUpdates && render.needsImportantRebuild()) {
                this.importantRebuildQueue.enqueue(render);
            } else {
                this.rebuildQueue.enqueue(render);
            }
        } else if (render.canRebuild() && !render.getData().isEmpty() && render.needsSort()) {
            this.sortQueue.enqueue(render);
        }

        if (this.useFogCulling && render.getSquaredDistanceXZ(this.cameraX, this.cameraZ) >= this.fogRenderCutoff) {
            return;
        }

        if (!render.isEmpty()) {
            this.addChunkToRenderLists(render);
            this.addEntitiesToRenderLists(render);
        }
    }

    private void addChunkToRenderLists(ChunkRenderContainer<T> render) {
        int visibleFaces = this.computeVisibleFaces(render) & render.getFacesWithData();

        if (visibleFaces == 0) {
            return;
        }

        boolean added = false;
        T[] states = render.getGraphicsStates();

        for (int i = 0; i < states.length; i++) {
            T state = states[i];

            if (state != null) {
                ChunkRenderList<T> list = this.chunkRenderLists[i];
                list.add(state, (this.translucencySorting && BlockRenderPass.VALUES[i].isTranslucent()) ? (ChunkFaceFlags.ALL & render.getFacesWithData()) : visibleFaces);

                added = true;
            }
        }

        if (added) {
            if (render.isTickable()) {
                this.tickableChunks.add(render);
            }

            this.visibleChunkCount++;
        }
    }

    private int computeVisibleFaces(ChunkRenderContainer<T> render) {
        // If chunk face culling is disabled, render all faces
        if (!this.useBlockFaceCulling) {
            return ChunkFaceFlags.ALL;
        }

        ChunkRenderBounds bounds = render.getBounds();

        // Always render groups of vertices not belonging to any given face
        int visibleFaces = ChunkFaceFlags.UNASSIGNED;

        if (this.cameraY > (bounds.y1 - 3)) {
            visibleFaces |= ChunkFaceFlags.UP;
        }

        if (this.cameraY < (bounds.y2 + 3)) {
            visibleFaces |= ChunkFaceFlags.DOWN;
        }

        if (this.cameraX > (bounds.x1 - 3)) {
            visibleFaces |= ChunkFaceFlags.EAST;
        }

        if (this.cameraX < (bounds.x2 + 3)) {
            visibleFaces |= ChunkFaceFlags.WEST;
        }

        if (this.cameraZ > (bounds.z1 - 3)) {
            visibleFaces |= ChunkFaceFlags.SOUTH;
        }

        if (this.cameraZ < (bounds.z2 + 3)) {
            visibleFaces |= ChunkFaceFlags.NORTH;
        }

        return visibleFaces;
    }

    private void addEntitiesToRenderLists(ChunkRenderContainer<T> render) {
        if (!render.getData().getBanners().isEmpty()) visibleBanners.addAll(render.getData().getBanners());
        Collection<TileEntity> blockEntities = render.getData().getBlockEntities();

        if (!blockEntities.isEmpty()) {
            this.visibleBlockEntities.addAll(blockEntities);
        }
    }

    public ChunkRenderContainer<T> getRender(int x, int y, int z) {
        ChunkRenderColumn<T> column = this.columns.get(ChunkPos.asLong(x, z));

        if (column == null) {
            return null;
        }

        return column.getRender(y);
    }

    private void reset() {
        this.rebuildQueue.clear();
        this.importantRebuildQueue.clear();
        this.sortQueue.clear();

        this.visibleBlockEntities.clear();
        this.visibleBanners.clear();

        for (ChunkRenderList<T> list : this.chunkRenderLists) {
            list.reset();
        }

        this.tickableChunks.clear();

        this.visibleChunkCount = 0;
    }

    private void unloadPending() {
        while (!this.unloadQueue.isEmpty()) {
            this.unloadQueue.dequeue()
                    .delete();
        }
    }

    public Collection<TileEntity> getVisibleBlockEntities() {
        return this.visibleBlockEntities;
    }

    @Override
    public void onChunkAdded(int x, int z) {
        this.loadChunk(x, z);
    }

    @Override
    public void onChunkRemoved(int x, int z) {
        this.unloadChunk(x, z);
    }

    private void loadChunk(int x, int z) {
        ChunkRenderColumn<T> column = new ChunkRenderColumn<>(x, z);
        ChunkRenderColumn<T> prev;

        if ((prev = this.columns.put(ChunkPos.asLong(x, z), column)) != null) {
            this.unloadSections(prev);
        }

        this.connectNeighborColumns(column);
        this.loadSections(column);
        this.builder.onChunkColumnChanged(x, z);

        this.dirty = true;
    }

    private void unloadChunk(int x, int z) {
        this.builder.onChunkColumnChanged(x, z);
        ChunkRenderColumn<T> column = this.columns.remove(ChunkPos.asLong(x, z));

        if (column == null) {
            return;
        }

        this.disconnectNeighborColumns(column);
        this.unloadSections(column);

        this.dirty = true;
    }

    private void loadSections(ChunkRenderColumn<T> column) {
        int x = column.getX();
        int z = column.getZ();

        for (int y = 0; y < 16; y++) {
            ChunkRenderContainer<T> render = this.createChunkRender(column, x, y, z);
            column.setRender(y, render);

            this.culler.onSectionLoaded(x, y, z, render.getId());
        }
    }

    private void unloadSections(ChunkRenderColumn<T> column) {
        int x = column.getX();
        int z = column.getZ();

        for (int y = 0; y < 16; y++) {
            ChunkRenderContainer<T> render = column.getRender(y);

            if (render != null) {
                this.removeTranslucentRender(render);
                this.unloadQueue.enqueue(render);
                this.renders.remove(render.getId());
            }

            this.culler.onSectionUnloaded(x, y, z);
        }
    }

    private void connectNeighborColumns(ChunkRenderColumn<T> column) {
        for (EnumFacing dir : DirectionUtil.ALL_DIRECTIONS) {
            ChunkRenderColumn<T> adj = this.getAdjacentColumn(column, dir);

            if (adj != null) {
                adj.setAdjacentColumn(dir.getOpposite(), column);
            }

            column.setAdjacentColumn(dir, adj);
        }
    }

    private void disconnectNeighborColumns(ChunkRenderColumn<T> column) {
        for (EnumFacing dir : DirectionUtil.ALL_DIRECTIONS) {
            ChunkRenderColumn<T> adj = column.getAdjacentColumn(dir);

            if (adj != null) {
                adj.setAdjacentColumn(dir.getOpposite(), null);
            }

            column.setAdjacentColumn(dir, null);
        }
    }

    private ChunkRenderColumn<T> getAdjacentColumn(ChunkRenderColumn<T> column, EnumFacing dir) {
        return this.getColumn(column.getX() + dir.getXOffset(), column.getZ() + dir.getZOffset());
    }

    private ChunkRenderColumn<T> getColumn(int x, int z) {
        return this.columns.get(ChunkPos.asLong(x, z));
    }

    private ChunkRenderContainer<T> createChunkRender(ChunkRenderColumn<T> column, int x, int y, int z) {
        ChunkRenderContainer<T> render = new ChunkRenderContainer<>(this.backend, this.renderer, x, y, z, column);
        final ExtendedBlockStorage array = this.world.getChunk(x, z).getBlockStorageArray()[y];

        if (array == null || array.isEmpty()) {
            render.setData(ChunkRenderData.EMPTY);
        } else {
            render.scheduleRebuild(false);
        }

        render.setId(this.renders.add(render));

        return render;
    }

    /** LiteOptimizer (bench): the sections of the solid pass render list, in render order, as "x y z" */
    public java.util.List<String> debugRenderList() {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (int pass = 0; pass < this.chunkRenderLists.length; pass++) {
            ChunkRenderListIterator<T> it = this.chunkRenderLists[pass].iterator(false);
            while (it.hasNext()) {
                T s = it.getGraphicsState();
                out.add(BlockRenderPass.VALUES[pass].name() + " " + s.getX() + " " + s.getY() + " " + s.getZ());
                it.advance();
            }
        }
        return out;
    }

    public void renderLayer(BlockRenderPass pass, double x, double y, double z) {
        ChunkRenderList<T> chunkRenderList = this.chunkRenderLists[pass.ordinal()];
        this.drawLayer(pass, chunkRenderList.iterator(pass.isTranslucent()), x, y, z);
    }

    public int renderShadowLayer(BlockRenderPass pass, ICamera lightCamera, double x, double y, double z) {
        if (this.shadowRenderList == null) {
            this.shadowRenderList = new ChunkRenderList<>();
        }
        int sections = 0;
        try {
            for (Object slot : this.renders.getElements()) {
                if (slot == null) {
                    continue;
                }
                @SuppressWarnings("unchecked")
                ChunkRenderContainer<T> render = (ChunkRenderContainer<T>) slot;
                T state = render.getGraphicsState(pass);
                if (state == null) {
                    continue;
                }
                int originX = render.getOriginX();
                int originY = render.getOriginY();
                int originZ = render.getOriginZ();
                AxisAlignedBB bounds = new AxisAlignedBB(originX - 1, originY - 1, originZ - 1,
                        originX + 17, originY + 17, originZ + 17);
                if (lightCamera.isBoundingBoxInFrustum(bounds)) {
                    this.shadowRenderList.add(state, ChunkFaceFlags.ALL & render.getFacesWithData());
                    sections++;
                }
            }
            this.drawLayer(pass, this.shadowRenderList.iterator(false), x, y, z);
            return sections;
        } finally {
            this.shadowRenderList.reset();
        }
    }

    private void drawLayer(BlockRenderPass pass, ChunkRenderListIterator<T> iterator, double x, double y, double z) {

        RenderDevice device = RenderDevice.INSTANCE;
        CommandList commandList = device.createCommandList();

        this.backend.begin();
        // Ensure multidraw regions are ordered appropriately
        if(this.backend instanceof MultidrawChunkRenderBackend) {
            ((MultidrawChunkRenderBackend) this.backend).setReverseRegions(pass.isTranslucent());
        }
        try {
            this.backend.render(commandList, iterator, new ChunkCameraContext(x, y, z));
        } finally {
            this.backend.end();
        }

        commandList.flush();
    }

    public void tickVisibleRenders() {
        for (ChunkRenderContainer<T> render : this.tickableChunks) {
            render.tick();
        }
    }

    public boolean isChunkVisible(int x, int y, int z) {
        return this.culler.isSectionVisible(x, y, z);
    }

    public boolean isEntitySectionVisible(int x, int y, int z) {
        return this.culler.isEntitySectionVisible(x, y, z);
    }

    public void updateChunks() {
        this.builder.cleanupSectionCache();

        boolean immediate = TweakerooCompat.forceChunkBuildsOnMainThread();
        int budget = this.builder.getSchedulingBudget();
        int submitted = 0;

        while (!this.importantRebuildQueue.isEmpty()) {
            ChunkRenderContainer<T> render = this.importantRebuildQueue.dequeue();

            if (render == null || !render.needsRebuild()) {
                continue;
            }
            
            // Do not allow distant chunks to block rendering
            if (immediate) {
                this.builder.scheduleRebuildTaskImmediate(render);
            } else if (this.alwaysDeferChunkUpdates || !this.isChunkPrioritized(render)) {
                this.builder.deferRebuild(render);
            } else {
                this.builder.scheduleRebuildTaskAsync(render);
            }

            this.dirty = true;
            submitted++;
            // Limit quantity of updates submitted if we are deferring all important builds
            if (!immediate && this.alwaysDeferChunkUpdates && submitted >= budget)
                break;
        }

        // Each rebuild copies its neighbourhood on this thread, and the budget grows with the worker count
        long deadline = System.nanoTime() + DEFERRED_SCHEDULE_BUDGET_NS;
        boolean scheduledAny = false;

        while ((immediate || (submitted < budget && (!scheduledAny || System.nanoTime() - deadline < 0)))
                && !this.rebuildQueue.isEmpty()) {
            ChunkRenderContainer<T> render = this.rebuildQueue.dequeue();

            if (render == null || !render.needsRebuild()) {
                continue;
            }

            if (immediate) {
                this.builder.scheduleRebuildTaskImmediate(render);
            } else {
                this.builder.deferRebuild(render);
            }
            scheduledAny = true;
            submitted++;
        }

        // always do at least one sort
        boolean sortedAnything = false;
        while ((!sortedAnything || submitted < budget) && !this.sortQueue.isEmpty()) {
            ChunkRenderContainer<T> render = this.sortQueue.dequeue();

            if (render == null || !render.needsSort()) {
                continue;
            }

            this.builder.deferSort(render);
            sortedAnything = true;
            submitted++;
        }

        this.dirty |= submitted > 0;

        if (!immediate && submitted == 0) {
            this.buildHiddenSections(Math.min(HIDDEN_BUILDS_PER_FRAME, budget));
        }

        // Try to complete some other work on the main thread while we wait for rebuilds to complete
        // (onChunkRenderUpdates marks the render lists dirty when an upload affects them)
        this.builder.performPendingUploads();

        // See if there are failed builds
        this.builder.handleFailures();

        if (this.builder.enqueueFutureUploads()) {
            this.dirty = true;
            this.builder.performPendingUploads();
        }
    }

    /**
     * Only sections in view are queued for building, so without this a quick turn has to build everything
     * that was behind the camera at once.
     */
    private void buildHiddenSections(int limit) {
        IntArrayList sections = this.culler.getSectionsAroundCamera();

        for (int scanned = Math.min(HIDDEN_SCAN_PER_FRAME, sections.size()); scanned > 0 && limit > 0; scanned--) {
            if (this.hiddenScanPos >= sections.size()) {
                this.hiddenScanPos = 0;
            }

            // The list can be older than the last unload, so the id may be free or reused
            ChunkRenderContainer<T> render = this.renders.get(sections.getInt(this.hiddenScanPos++));

            if (render != null && render.needsRebuild() && render.canRebuild()) {
                this.builder.deferRebuild(render);
                limit--;
            }
        }
    }

    public void markDirty() {
        this.dirty = true;
    }

    public boolean isDirty() {
        return this.dirty;
    }

    public void restoreChunks(LongCollection chunks) {
        LongIterator it = chunks.iterator();

        while (it.hasNext()) {
            long pos = it.nextLong();

            this.loadChunk(MathChunkPos.getX(pos), MathChunkPos.getZ(pos));
        }
    }

    public boolean isBuildComplete() {
        return this.importantRebuildQueue.isEmpty() && this.rebuildQueue.isEmpty()
                && this.sortQueue.isEmpty() && !this.builder.hasPendingWork();
    }

    public void setCameraPosition(double x, double y, double z) {
        this.builder.setCameraPosition(x, y, z);
    }

    private boolean destroyed;

    public void destroy() {
        this.destroyed = true;
        this.reset();
        this.builder.stopWorkers();

        for (ChunkRenderColumn<T> column : this.columns.values()) {
            this.unloadSections(column);
        }

        this.unloadPending();
        this.translucentRenders.clear();
        this.columns.clear();
    }

    public int getTotalSections() {
        return this.columns.size() * 16;
    }

    public int getRebuildQueueSize() {
        return this.rebuildQueue.size();
    }

    public int getImportantRebuildQueueSize() {
        return this.importantRebuildQueue.size();
    }

    private void scheduleRebuildOffThread(int x, int y, int z, boolean important) {
        Minecraft.getMinecraft().addScheduledTask(() -> this.scheduleRebuild(x, y, z, important));
    }

    public void scheduleRebuild(int x, int y, int z, boolean important) {
        // Some mods try to schedule rebuilds off the main thread. This is dangerous,
        // but the vanilla renderer seems to tolerate it. Our hashmaps are not thread-safe
        // so the best solution is to do what the server chunk system does and handle this
        // on the main thread.
        if (Thread.currentThread() != renderThread) {
            this.scheduleRebuildOffThread(x, y, z, important);
            return;
        }

        if (this.destroyed) {
            return;
        }

        this.culler.invalidateCameraVisibility(x, y, z);
        ChunkRenderContainer<T> render = this.getRender(x, y, z);

        if (render != null) {
            // Nearby chunks are always rendered immediately
            important = important || this.isChunkPrioritized(render);

            // Only enqueue chunks for updates if they aren't already enqueued for an update
            //
            // We should avoid rebuilding chunks that aren't visible by using data from the occlusion culler, however
            // that is not currently feasible because occlusion culling data is only ever updated when chunks are
            // rebuilt. Computation of occlusion data needs to be isolated from chunk rebuilds for that to be feasible.
            //
            // TODO: Avoid rebuilding chunks that aren't visible to the player
            if (render.scheduleRebuild(important) && render.canRebuild()) {
                (render.needsImportantRebuild() ? this.importantRebuildQueue : this.rebuildQueue)
                        .enqueue(render);
            }

            this.dirty = true;
        }

        this.builder.onChunkDataChanged(x, y, z);
    }

    public boolean isChunkPrioritized(ChunkRenderContainer<T> render) {
        return render != null && render.getSquaredDistance(this.cameraX, this.cameraY, this.cameraZ) <= NEARBY_CHUNK_DISTANCE;
    }

    public int getVisibleChunkCount() {
        return this.visibleChunkCount;
    }

    public void onChunkRenderUpdates(int x, int y, int z, ChunkRenderData data) {
        this.culler.onSectionStateChanged(x, y, z, data.getOcclusionData());

        // The render lists only depend on the sections the last search reached
        if (this.culler.isSectionVisible(x, y, z)) {
            this.dirty = true;
        }

        ChunkRenderContainer<T> render = this.getRender(x, y, z);
        if (render != null) {
            this.updateTranslucentRender(render, data.isTranslucentSortable());
        }
    }

    private void updateTranslucentRender(ChunkRenderContainer<T> render, boolean sortable) {
        if (sortable) {
            if (render.getTranslucentListIndex() < 0) {
                render.setTranslucentListIndex(this.translucentRenders.size());
                this.translucentRenders.add(render);
            }
        } else {
            this.removeTranslucentRender(render);
        }
    }

    private void removeTranslucentRender(ChunkRenderContainer<T> render) {
        int idx = render.getTranslucentListIndex();
        if (idx < 0) {
            return;
        }
        int lastIdx = this.translucentRenders.size() - 1;
        if (idx != lastIdx) {
            ChunkRenderContainer<T> moved = this.translucentRenders.get(lastIdx);
            this.translucentRenders.set(idx, moved);
            moved.setTranslucentListIndex(idx);
        }
        this.translucentRenders.remove(lastIdx);
        render.setTranslucentListIndex(-1);
    }
}
