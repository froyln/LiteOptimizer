package me.jellysquid.mods.sodium.client.render.chunk;

import me.jellysquid.mods.sodium.client.SodiumClientMod;
import me.jellysquid.mods.sodium.client.gl.device.RenderDevice;
import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.data.ChunkRenderBounds;
import me.jellysquid.mods.sodium.client.render.chunk.data.ChunkRenderData;
import me.jellysquid.mods.sodium.client.render.chunk.format.hfp.HFPModelVertexType;
import me.jellysquid.mods.sodium.client.render.chunk.passes.BlockRenderPass;
import me.jellysquid.mods.sodium.client.render.texture.SpriteUtil;
import me.jellysquid.mods.sodium.client.util.math.ChunkSectionPos;
import me.jellysquid.mods.sodium.client.util.math.FrustumExtended;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.math.BlockPos;

import java.lang.reflect.Array;
import java.util.concurrent.CompletableFuture;

/**
 * The render state object for a chunk section. This contains all the graphics state for each render pass along with
 * data about the render in the chunk visibility graph.
 */
public class ChunkRenderContainer<T extends ChunkGraphicsState> {
    private final SodiumWorldRenderer worldRenderer;
    private final int chunkX, chunkY, chunkZ;

    private final T[] graphicsStates;
    private final ChunkRenderColumn<T> column;
    private final int renderMargin;

    private ChunkRenderData data = ChunkRenderData.ABSENT;
    private CompletableFuture<Void> rebuildTask = null;
    // Prevent a late async result from replacing a newer synchronous rebuild.
    private long buildRevision;
    private long dataRevision;

    private boolean needsRebuild;
    private boolean needsImportantRebuild;

    private boolean needsSort;
    private boolean retrySort;

    private boolean tickable;
    private int id;

    private boolean rebuildableForTranslucents;
    private float lastSortCamX;
    private float lastSortCamY;
    private float lastSortCamZ;
    private boolean hasSortCam;
    private int translucentListIndex = -1;

    public ChunkRenderContainer(ChunkRenderBackend<T> backend, SodiumWorldRenderer worldRenderer, int chunkX, int chunkY, int chunkZ, ChunkRenderColumn<T> column) {
        this.worldRenderer = worldRenderer;

        this.chunkX = chunkX;
        this.chunkY = chunkY;
        this.chunkZ = chunkZ;

        //noinspection unchecked
        this.graphicsStates = (T[]) Array.newInstance(backend.getGraphicsStateType(), BlockRenderPass.COUNT);
        this.rebuildableForTranslucents = false;
        this.column = column;
        this.renderMargin = backend.getVertexType() instanceof HFPModelVertexType ? 8 : 0;
    }

    /**
     * Cancels any pending tasks to rebuild the chunk. If the result of any pending tasks has not been processed yet,
     * those will also be discarded when processing finally happens.
     */
    public long cancelRebuildTask() {
        this.buildRevision++;
        this.needsRebuild = false;
        this.needsImportantRebuild = false;
        this.needsSort = false;
        this.retrySort = false;

        if (this.rebuildTask != null) {
            this.rebuildTask.cancel(false);
            this.rebuildTask = null;
        }
        return this.buildRevision;
    }

    public long getBuildRevision() {
        return this.buildRevision;
    }

    public boolean hasPendingBuild() {
        return this.dataRevision != this.buildRevision;
    }

    public ChunkRenderData getData() {
        return this.data;
    }

    /**
     * @return True if the render's state is out of date with the world state
     */
    public boolean needsRebuild() {
        return this.needsRebuild;
    }

    /**
     * @return True if the render's rebuild should be performed as blocking
     */
    public boolean needsImportantRebuild() {
        return this.needsImportantRebuild;
    }

    public boolean needsSort() {
        return (this.needsSort || this.retrySort) && !this.needsRebuild && !this.hasPendingBuild();
    }

    /**
     * Deletes all data attached to this render and drops any pending tasks. This should be used when the render falls
     * out of view or otherwise needs to be destroyed. After the render has been destroyed, the object can no longer
     * be used.
     */
    public void delete() {
        this.cancelRebuildTask();
        this.setData(ChunkRenderData.ABSENT);
        this.deleteGraphicsState();
    }

    private void deleteGraphicsState() {
        T[] states = this.graphicsStates;

        for (int i = 0; i < states.length; i++) {
            T state = states[i];

            if (state != null) {
                state.delete(RenderDevice.INSTANCE.createCommandList());
                states[i] = null;
            }
        }
    }

    public boolean shouldRebuildForTranslucents() {
        return this.rebuildableForTranslucents;
    }

    public void setRebuildForTranslucents(boolean flag) {
        this.rebuildableForTranslucents = flag;
    }

    public int getTranslucentListIndex() {
        return this.translucentListIndex;
    }

    public void setTranslucentListIndex(int idx) {
        this.translucentListIndex = idx;
    }

    public void markTranslucentSorted(float camX, float camY, float camZ) {
        this.lastSortCamX = camX;
        this.lastSortCamY = camY;
        this.lastSortCamZ = camZ;
        this.hasSortCam = true;
    }

    /**
     * Plane-aware translucent re-sort predicate:
     * - skips sections with {@code <= 1} translucent quad,
     * - skips flat single-plane sections (water/ice/glass wall) unless the camera crossed the plane,
     * - re-sorts multi-plane sections within 24 blocks after {@code > 0.5} block movement, or beyond
     *   24 blocks only when the view ray angle from the section center changes by {@code > 1.5 deg}.
     */
    public boolean shouldScheduleTranslucentSort(float camX, float camY, float camZ) {
        if (!this.rebuildableForTranslucents || this.data.getTranslucentQuadCount() <= 1) {
            return false;
        }
        return shouldSortStatic(
            this.data.getTranslucentPlaneAxis(),
            this.data.getTranslucentPlaneCoord(),
            this.getOriginX() + 8.0F,
            this.getOriginY() + 8.0F,
            this.getOriginZ() + 8.0F,
            this.hasSortCam,
            this.lastSortCamX, this.lastSortCamY, this.lastSortCamZ,
            camX, camY, camZ
        );
    }

    public static boolean shouldSortStatic(
            int planeAxis, float planeCoord,
            float centerX, float centerY, float centerZ,
            boolean hasPrev, float prevX, float prevY, float prevZ,
            float camX, float camY, float camZ) {
        if (!hasPrev) {
            return true;
        }
        if (planeAxis >= 0) {
            float cur = planeAxis == 0 ? camX : (planeAxis == 1 ? camY : camZ);
            float prev = planeAxis == 0 ? prevX : (planeAxis == 1 ? prevY : prevZ);
            float dCur = cur - planeCoord;
            float dPrev = prev - planeCoord;
            return (dCur < 0.0F && dPrev >= 0.0F) || (dCur > 0.0F && dPrev <= 0.0F);
        }
        float vx = camX - centerX;
        float vy = camY - centerY;
        float vz = camZ - centerZ;
        float distSq = vx * vx + vy * vy + vz * vz;

        float px = prevX - centerX;
        float py = prevY - centerY;
        float pz = prevZ - centerZ;
        float prevDistSq = px * px + py * py + pz * pz;

        if (distSq < 576.0F || prevDistSq < 576.0F) {
            if ((distSq < 576.0F) != (prevDistSq < 576.0F)) {
                return true;
            }
            float dx = camX - prevX;
            float dy = camY - prevY;
            float dz = camZ - prevZ;
            return (dx * dx + dy * dy + dz * dz) > 0.25F;
        }
        float dot = vx * px + vy * py + vz * pz;
        if (dot <= 0.0F) {
            return true;
        }
        // cos(1.5 deg) ~= 0.99965732 => cos^2 ~= 0.99931476
        return (double) dot * (double) dot < 0.99931476D * (double) distSq * (double) prevDistSq;
    }


    public void setData(ChunkRenderData info) {
        if (info == null) {
            throw new NullPointerException("Mesh information must not be null");
        }

        this.worldRenderer.onChunkRenderUpdated(this.chunkX, this.chunkY, this.chunkZ, this.data, info);
        this.data = info;
        this.dataRevision = this.buildRevision;
        this.rebuildableForTranslucents = info.isTranslucentSortable();
        if (!this.rebuildableForTranslucents) {
            this.hasSortCam = false;
        }

        this.tickable = !info.getAnimatedSprites().isEmpty();
    }

    /**
     * Marks this render as needing an update. Important updates are scheduled as "blocking" and will prevent the next
     * frame from being rendered until the update is performed.
     * @param important True if the update is blocking, otherwise false
     */
    public boolean scheduleRebuild(boolean important) {
        boolean changed = !this.needsRebuild || (!this.needsImportantRebuild && important);

        this.needsImportantRebuild |= important;
        this.needsRebuild = true;
        this.needsSort = false;

        return changed;
    }

    public boolean scheduleSort(boolean important) {
        if (this.needsRebuild || this.hasPendingBuild()) {
            // Keep the camera request until the pending result is applied. A subsequent
            // rebuild can consume it too, because that rebuild uses the latest camera.
            this.retrySort = true;
            return false;
        }

        boolean changed = !this.needsSort;
        this.needsSort = true;

        return changed;
    }

    /**
     * @return True if the chunk render contains no data, otherwise false
     */
    public boolean isEmpty() {
        return this.data.isEmpty();
    }

    /**
     * Returns the chunk section position which this render refers to in the world.
     */
    public ChunkSectionPos getChunkPos() {
        return ChunkSectionPos.from(this.chunkX, this.chunkY, this.chunkZ);
    }

    /**
     * Tests if the given chunk render is visible within the provided frustum.
     * @param frustum The frustum to test against
     * @return True if visible, otherwise false
     */
    public boolean isOutsideFrustum(FrustumExtended frustum) {
        float x = this.getOriginX();
        float y = this.getOriginY();
        float z = this.getOriginZ();

        return !frustum.fastAabbTest(x, y, z, x + 16.0f, y + 16.0f, z + 16.0f);
    }

    /**
     * Ensures that all resources attached to the given chunk render are "ticked" forward. This should be called every
     * time before this render is drawn if {@link ChunkRenderContainer#isTickable()} is true.
     */
    public void tick() {
        for (TextureAtlasSprite sprite : this.data.getAnimatedSprites()) {
            SpriteUtil.markSpriteActive(sprite);
        }
    }

    /**
     * @return The x-coordinate of the origin position of this chunk render
     */
    public int getOriginX() {
        return this.chunkX << 4;
    }

    /**
     * @return The y-coordinate of the origin position of this chunk render
     */
    public int getOriginY() {
        return this.chunkY << 4;
    }

    /**
     * @return The z-coordinate of the origin position of this chunk render
     */
    public int getOriginZ() {
        return this.chunkZ << 4;
    }

    public int getRenderX() {
        return this.getOriginX() - this.renderMargin;
    }

    public int getRenderY() {
        return this.getOriginY() - this.renderMargin;
    }

    public int getRenderZ() {
        return this.getOriginZ() - this.renderMargin;
    }

    /**
     * @return The squared distance from the center of this chunk in the world to the given position
     */
    public double getSquaredDistance(double x, double y, double z) {
        double xDist = x - this.getCenterX();
        double yDist = y - this.getCenterY();
        double zDist = z - this.getCenterZ();

        return (xDist * xDist) + (yDist * yDist) + (zDist * zDist);
    }

    /**
     * @return The x-coordinate of the center position of this chunk render
     */
    private double getCenterX() {
        return this.getOriginX() + 8.0D;
    }

    /**
     * @return The y-coordinate of the center position of this chunk render
     */
    private double getCenterY() {
        return this.getOriginY() + 8.0D;
    }

    /**
     * @return The z-coordinate of the center position of this chunk render
     */
    private double getCenterZ() {
        return this.getOriginZ() + 8.0D;
    }

    public BlockPos getRenderOrigin() {
        return new BlockPos(this.getRenderX(), this.getRenderY(), this.getRenderZ());
    }

    public T[] getGraphicsStates() {
        return this.graphicsStates;
    }

    public void setGraphicsState(BlockRenderPass pass, T state) {
        this.graphicsStates[pass.ordinal()] = state;
    }

    /**
     * @return The squared distance from the center of this chunk in the world to the given position
     */
    public double getSquaredDistanceXZ(double x, double z) {
        double xDist = x - this.getCenterX();
        double zDist = z - this.getCenterZ();

        return (xDist * xDist) + (zDist * zDist);
    }

    public int getChunkX() {
        return this.chunkX;
    }

    public int getChunkY() {
        return this.chunkY;
    }

    public int getChunkZ() {
        return this.chunkZ;
    }

    public ChunkRenderBounds getBounds() {
        return this.data.getBounds();
    }

    public T getGraphicsState(BlockRenderPass pass) {
        return this.graphicsStates[pass.ordinal()];
    }

    public boolean isTickable() {
        return this.tickable;
    }

    public int getFacesWithData() {
        return this.data.getFacesWithData();
    }

    /**
     * LiteOptimizer: vanilla builds every section of its grid as soon as its own chunk is loaded,
     * reading unloaded neighbours as the blank chunk (air, full sky light, plains); the faces
     * toward them are drawn and the section is rebuilt when the neighbour arrives
     * (markBlockRangeForRenderUpdate's ±1 reaches it). Waiting for the neighbours would leave the
     * outermost ring of the render distance unbuilt — a different picture.
     */
    public boolean canRebuild() {
        return true;
    }

    public void setId(int id) {
        this.id = id;
    }

    public int getId() {
        return this.id;
    }

    @Override
    public String toString() {
        return String.format("ChunkRenderContainer at chunk (%d, %d, %d) from (%d, %d, %d) to (%d, %d, %d)",
                this.chunkX, this.chunkY, this.chunkZ,
                this.getOriginX(), this.getOriginY(), this.getOriginZ(),
                this.getOriginX() + 15, this.getOriginY() + 15, this.getOriginZ() + 15);
    }
}
