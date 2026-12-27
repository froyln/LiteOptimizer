package me.jellysquid.mods.sodium.client.render.chunk.backends.multidraw;

import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.config.Option;
import dev.froyln.liteoptimizer.render.instanced.PersistentRingBuffer;
import it.unimi.dsi.fastutil.objects.ObjectArrayFIFOQueue;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import me.jellysquid.mods.sodium.client.gl.arena.GlBufferArena;
import me.jellysquid.mods.sodium.client.gl.arena.GlBufferSegment;
import me.jellysquid.mods.sodium.client.gl.attribute.GlVertexAttribute;
import me.jellysquid.mods.sodium.client.gl.attribute.GlVertexAttributeBinding;
import me.jellysquid.mods.sodium.client.gl.attribute.GlVertexAttributeFormat;
import me.jellysquid.mods.sodium.client.gl.buffer.*;
import me.jellysquid.mods.sodium.client.gl.device.DrawCommandList;
import me.jellysquid.mods.sodium.client.gl.func.GlFunctions;
import me.jellysquid.mods.sodium.client.gl.device.CommandList;
import me.jellysquid.mods.sodium.client.gl.device.RenderDevice;
import me.jellysquid.mods.sodium.client.gl.tessellation.GlPrimitiveType;
import me.jellysquid.mods.sodium.client.gl.tessellation.GlTessellation;
import me.jellysquid.mods.sodium.client.gl.tessellation.TessellationBinding;
import me.jellysquid.mods.sodium.client.gl.util.BufferSlice;
import me.jellysquid.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import me.jellysquid.mods.sodium.client.model.vertex.type.ChunkVertexType;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkCameraContext;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkRenderContainer;
import me.jellysquid.mods.sodium.client.render.chunk.compile.ChunkBuildResult;
import me.jellysquid.mods.sodium.client.render.chunk.data.ChunkMeshData;
import me.jellysquid.mods.sodium.client.render.chunk.data.ChunkRenderData;
import me.jellysquid.mods.sodium.client.render.chunk.format.ChunkMeshAttribute;
import me.jellysquid.mods.sodium.client.render.chunk.lists.ChunkRenderListIterator;
import me.jellysquid.mods.sodium.client.render.chunk.passes.BlockRenderPass;
import me.jellysquid.mods.sodium.client.render.chunk.region.ChunkRegion;
import me.jellysquid.mods.sodium.client.render.chunk.region.ChunkRegionManager;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ChunkRenderShaderBackend;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ChunkShaderBindingPoints;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.util.Util;
import net.minecraft.util.text.TextFormatting;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;

import java.nio.ByteBuffer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shader-based chunk renderer which makes use of a custom memory allocator on top of large buffer objects to allow
 * for draw call batching without buffer switching.
 *
 * The biggest bottleneck after setting up vertex attribute state is the sheer number of buffer switches and draw calls
 * being performed. In vanilla, the game uses one buffer for every chunk section, which means we need to bind, setup,
 * and draw every chunk individually.
 *
 * In order to reduce the number of these calls, we need to firstly reduce the number of buffer switches. We do this
 * through sub-dividing the world into larger "chunk regions" which then have one large buffer object in OpenGL. From
 * here, we can allocate slices of this buffer to each individual chunk and then only bind it once before drawing. Then,
 * our draw calls can simply point to individual sections within the buffer by manipulating the offset and count
 * parameters.
 *
 * However, an unfortunate consequence is that if we run out of space in a buffer, we need to re-allocate the entire
 * storage, which can take a ton of time! With old OpenGL 2.1 code, the only way to do this would be to copy the buffer's
 * memory from the graphics card over the host bus into CPU memory, allocate a new buffer, and then copy it back over
 * the bus and into graphics card. For reasons that should be obvious, this is extremely inefficient and requires the
 * CPU and GPU to be synchronized.
 *
 * If we make use of more modern OpenGL 3.0 features, we can avoid this transfer over the memory bus and instead just
 * perform the copy between buffers in GPU memory with the aptly named "copy buffer" function. It's still not blazing
 * fast, but it's much better than what we're stuck with in older versions. We can help prevent these re-allocations by
 * sizing our buffers to be a bit larger than what we expect all the chunk data to be, but this wastes memory.
 *
 * In the initial implementation, this solution worked fine enough, but the amount of time being spent on uploading
 * chunks to the large buffers was now a magnitude more than what it was before all of this and it made chunk updates
 * *very* slow. It took some tinkering to figure out what was going wrong here, but at least on the NVIDIA drivers, it
 * seems that updating sub-regions of buffer memory hits some kind of slow path. A workaround for this problem is to
 * create a scratch buffer object and upload the chunk data there *first*, re-allocating the storage each time. Then,
 * you can copy the contents of the scratch buffer into the chunk region buffer, rise and repeat. I'm not happy with
 * this solution, but it performs surprisingly well across all hardware I tried.
 *
 * With both of these changes, the amount of CPU time taken by rendering chunks linearly decreases with the reduction
 * in buffer bind/setup/draw calls. Using the default settings of 4x2x4 chunk region buffers, the number of calls can be
 * reduced up to a factor of ~32x.
 */
public class MultidrawChunkRenderBackend extends ChunkRenderShaderBackend<MultidrawGraphicsState> {
    private static final Logger LOG = LogManager.getLogger("LiteOptimizer");

    private final ChunkRegionManager<MultidrawGraphicsState> bufferManager;

    private final ObjectArrayList<ChunkRegion<MultidrawGraphicsState>> pendingBatches = new ObjectArrayList<>();
    private final ObjectArrayFIFOQueue<ChunkRegion<MultidrawGraphicsState>> pendingUploads = new ObjectArrayFIFOQueue<>();

    private final boolean indexedTerrain;
    private final SharedQuadIndexBuffer sharedQuadIndexBuffer;
    private final boolean usePersistentRings;

    private final GlMutableBuffer uploadBuffer;
    private GlMutableBuffer uniformBuffer;
    private final GlMutableBuffer commandBuffer;

    private final WorkerMeshStaging staging;
    private final GlPersistentRingBuffer uploadRing;
    private final GlPersistentRingBuffer uniformRing;
    private final GlPersistentRingBuffer commandRing;

    private final ChunkDrawParamsVector uniformBufferBuilder;
    private final IndirectCommandBufferVector commandClientBufferBuilder;

    private int activeUniformBaseInstance;
    private int lastUploadRingVersion = -1;
    private boolean uniformRingActive;
    private boolean commandRingActive;
    private long commandRingSliceOffset;
    private int activeMaxQuads;

    public MultidrawChunkRenderBackend(RenderDevice device, ChunkVertexType vertexType) {
        super(vertexType);

        this.indexedTerrain = Config.isActive(Option.SODIUM_INDEXED_TERRAIN)
                && GlFunctions.isIndexedIndirectMultiDrawSupported();
        this.usePersistentRings = Config.isActive(Option.PERSISTENT_RING_BUFFERS)
                && PersistentRingBuffer.isSupported();
        this.sharedQuadIndexBuffer = this.indexedTerrain ? new SharedQuadIndexBuffer() : null;
        if (this.indexedTerrain) {
            LOG.info("[LiteOptimizer] sodium_indexed_terrain: active (GL_TRIANGLES + glMultiDrawElementsIndirect)");
        } else {
            LOG.info("[LiteOptimizer] sodium_indexed_terrain: fallback (GL_QUADS + glMultiDrawArraysIndirect)");
        }

        this.bufferManager = new ChunkRegionManager<>(device, this.indexedTerrain);

        this.uniformBufferBuilder = ChunkDrawParamsVector.create(2048);
        this.commandClientBufferBuilder = IndirectCommandBufferVector.create(2048, this.indexedTerrain);

        try (CommandList commands = device.createCommandList()) {
            this.uploadBuffer = this.usePersistentRings ? null : commands.createMutableBuffer(GlBufferUsage.GL_STREAM_DRAW);
            GlMutableBuffer uniform = null;
            try {
                uniform = this.usePersistentRings ? null : commands.createMutableBuffer(GlBufferUsage.GL_STATIC_DRAW);
                this.uniformBuffer = uniform;
                this.commandBuffer = (this.usePersistentRings || isWindowsIntelDriver())
                        ? null : commands.createMutableBuffer(GlBufferUsage.GL_STREAM_DRAW);
            } catch (RuntimeException | Error failure) {
                if (uniform != null) {
                    commands.deleteBuffer(uniform);
                }
                if (this.uploadBuffer != null) {
                    commands.deleteBuffer(this.uploadBuffer);
                }
                if (this.sharedQuadIndexBuffer != null) {
                    this.sharedQuadIndexBuffer.delete();
                }
                throw failure;
            }
        }

        this.staging = this.usePersistentRings ? WorkerMeshStaging.create(device, vertexType) : null;
        if (this.usePersistentRings) {
            this.uploadRing = new GlPersistentRingBuffer(device, GlBufferUsage.GL_STREAM_DRAW, GL31.GL_COPY_READ_BUFFER, 16, 524288);
            this.uniformRing = new GlPersistentRingBuffer(device, GlBufferUsage.GL_STREAM_DRAW, GL15.GL_ARRAY_BUFFER, 16, 65536);
            this.commandRing = isWindowsIntelDriver()
                    ? null : new GlPersistentRingBuffer(device, GlBufferUsage.GL_STREAM_DRAW, GL40.GL_DRAW_INDIRECT_BUFFER, this.indexedTerrain ? 20 : 16, 65536);
        } else {
            this.uploadRing = null;
            this.uniformRing = null;
            this.commandRing = null;
        }
    }

    @Override
    public WorkerMeshStaging workerStaging() {
        return this.staging;
    }

    @Override
    public void upload(CommandList commandList, Iterator<ChunkBuildResult<MultidrawGraphicsState>> queue) {
        try {
            if (queue != null) {
                this.setupUploadBatches(queue);
            }
            this.uploadPending(commandList);
            if (this.staging != null) this.staging.refresh();
        } finally {
            // A nonempty region queue prevents that region from being scheduled again.
            while (!this.pendingUploads.isEmpty()) {
                this.pendingUploads.dequeue().getUploadQueue().clear();
            }
        }
    }

    private void uploadPending(CommandList commandList) {
        if (this.uploadBuffer != null) {
            commandList.bindBuffer(GlBufferTarget.ARRAY_BUFFER, this.uploadBuffer);
        }

        while (!this.pendingUploads.isEmpty()) {
            ChunkRegion<MultidrawGraphicsState> region = this.pendingUploads.first();

            GlBufferArena arena = region.getBufferArena();
            GlBuffer buffer = arena.getBuffer();

            ObjectArrayList<ChunkBuildResult<MultidrawGraphicsState>> uploadQueue = region.getUploadQueue();
            try {
                this.uploadRegion(commandList, region, arena, uploadQueue);
            } finally {
                // Check if the tessellation needs to be updated
                // This happens whenever the backing buffer object for the arena changes, or if it hasn't already been created
                if (buffer != arena.getBuffer() && region.getTessellation() != null) {
                    commandList.deleteTessellation(region.getTessellation());
                    region.setTessellation(null);
                }
            }
            boolean uniformReady = (this.uniformRing != null && !this.uniformRing.isFailed())
                    ? this.uniformRing.isAllocated()
                    : (this.uniformBuffer != null);
            if (region.getTessellation() == null && uniformReady) {
                region.setTessellation(this.createRegionTessellation(commandList, arena.getBuffer()));
                region.setBoundUniformVersion((this.uniformRing != null && !this.uniformRing.isFailed())
                        ? this.uniformRing.getVersion() : -2);
            }

            uploadQueue.clear();
            this.pendingUploads.dequeue();
        }

        if (this.uploadBuffer != null) {
            commandList.invalidateBuffer(this.uploadBuffer);
        }
    }

    private void uploadRegion(CommandList commandList, ChunkRegion<MultidrawGraphicsState> region,
                              GlBufferArena arena, ObjectArrayList<ChunkBuildResult<MultidrawGraphicsState>> uploadQueue) {
        arena.prepareBuffer(commandList, getUploadQueuePayloadSize(uploadQueue));

        int totalRingBytes = 0;
        if (this.uploadRing != null && !this.uploadRing.isFailed()) {
            for (ChunkBuildResult<MultidrawGraphicsState> result : uploadQueue) {
                for (BlockRenderPass pass : result.passesToUpload) {
                    ChunkMeshData md = result.data.getMesh(pass);
                    if (md.hasVertexData() && (this.staging == null || !this.staging.owns(md))) {
                        int cap = md.getVertexData().buffer.capacity();
                        totalRingBytes += (cap + 15) & ~15;
                    }
                }
            }
        }
        ByteBuffer ringSlice = (totalRingBytes > 0) ? this.uploadRing.acquireSlice(totalRingBytes) : null;
        if (ringSlice != null && this.uploadRing.getVersion() != this.lastUploadRingVersion) {
            this.lastUploadRingVersion = this.uploadRing.getVersion();
            commandList.unbindBuffer(GlBufferTarget.COPY_READ_BUFFER);
        }
        int ringWriteOffset = 0;
        int ringBaseOffset = ringSlice != null ? this.uploadRing.getCurrentSliceOffset() : 0;
        GlMutableBuffer fallbackUpload = null;
        try {
            for (ChunkBuildResult<MultidrawGraphicsState> result : uploadQueue) {
                ChunkRenderContainer<MultidrawGraphicsState> render = result.render;
                ChunkRenderData data = result.data;

                for (BlockRenderPass pass : result.passesToUpload) {
                    MultidrawGraphicsState graphics = render.getGraphicsState(pass);

                    // De-allocate the existing buffer arena for this render
                    // This will allow it to be cheaply re-allocated just below
                    if (graphics != null) {
                        graphics.delete(commandList);
                        render.setGraphicsState(pass, null);
                    }

                    ChunkMeshData meshData = data.getMesh(pass);

                    if (meshData.hasVertexData()) {
                        VertexData upload = meshData.takeVertexData();
                        int size = upload.buffer.capacity();
                        GlBufferSegment segment;
                        int mappedOffset = this.staging != null ? this.staging.take(meshData) : -1;
                        if (mappedOffset >= 0) {
                            segment = arena.uploadBuffer(commandList, this.staging.buffer(), mappedOffset, size);
                        } else if (ringSlice != null) {
                            upload.buffer.limit(size);
                            upload.buffer.position(0);
                            ringSlice.limit(ringWriteOffset + size);
                            ringSlice.position(ringWriteOffset);
                            ringSlice.put(upload.buffer);
                            segment = arena.uploadBuffer(commandList, this.uploadRing, ringBaseOffset + ringWriteOffset, size);
                            ringWriteOffset += (size + 15) & ~15;
                        } else {
                            GlMutableBuffer targetBuf = this.uploadBuffer;
                            if (targetBuf == null) {
                                if (fallbackUpload == null) {
                                    fallbackUpload = commandList.createMutableBuffer(GlBufferUsage.GL_STREAM_DRAW);
                                }
                                targetBuf = fallbackUpload;
                            }
                            commandList.uploadData(targetBuf, upload.buffer);
                            segment = arena.uploadBuffer(commandList, targetBuf, 0, size);
                        }

                        try {
                            MultidrawGraphicsState graphicsState = new MultidrawGraphicsState(render, region, segment, meshData, this.vertexFormat);
                            if (pass.isTranslucent()) {
                                upload.buffer.limit(size);
                                upload.buffer.position(0);

                                graphicsState.setTranslucencyData(upload.buffer);
                            }
                            render.setGraphicsState(pass, graphicsState);
                        } catch (RuntimeException | Error failure) {
                            segment.delete();
                            throw failure;
                        }
                    }
                }

                render.setData(data);
            }
        } finally {
            if (ringSlice != null) {
                this.uploadRing.signalSliceDrawn();
            }
            if (fallbackUpload != null) {
                commandList.deleteBuffer(fallbackUpload);
            }
        }
    }

    private GlTessellation createRegionTessellation(CommandList commandList, GlBuffer buffer) {
        GlBuffer uniformRef = (this.uniformRing != null && !this.uniformRing.isFailed() && this.uniformRing.isAllocated())
                ? this.uniformRing : this.uniformBuffer;
        GlPrimitiveType primType = this.indexedTerrain ? GlPrimitiveType.TRIANGLES : GlPrimitiveType.QUADS;
        int eboId = this.indexedTerrain ? this.sharedQuadIndexBuffer.handle() : 0;
        return commandList.createTessellation(primType, new TessellationBinding[] {
                new TessellationBinding(buffer, new GlVertexAttributeBinding[] {
                        new GlVertexAttributeBinding(ChunkShaderBindingPoints.POSITION,
                                this.vertexFormat.getAttribute(ChunkMeshAttribute.POSITION)),
                        new GlVertexAttributeBinding(ChunkShaderBindingPoints.COLOR,
                                this.vertexFormat.getAttribute(ChunkMeshAttribute.COLOR)),
                        new GlVertexAttributeBinding(ChunkShaderBindingPoints.TEX_COORD,
                                this.vertexFormat.getAttribute(ChunkMeshAttribute.TEXTURE)),
                        new GlVertexAttributeBinding(ChunkShaderBindingPoints.LIGHT_COORD,
                                this.vertexFormat.getAttribute(ChunkMeshAttribute.LIGHT))
                }, false),
                new TessellationBinding(uniformRef, new GlVertexAttributeBinding[] {
                        new GlVertexAttributeBinding(ChunkShaderBindingPoints.MODEL_OFFSET,
                                new GlVertexAttribute(GlVertexAttributeFormat.FLOAT, 4, false, 0, 0))
                }, true)
        }, eboId);
    }

    private boolean reverseRegions = false;
    private ChunkCameraContext regionCamera;

    /**
     * Sets whether to reverse the order in which regions are drawn (fixes
     */
    public void setReverseRegions(boolean flag) {
        this.reverseRegions = flag;
    }

    @Override
    public void render(CommandList commandList, ChunkRenderListIterator<MultidrawGraphicsState> renders, ChunkCameraContext camera) {
        this.bufferManager.cleanup();

        try {
            this.setupDrawBatches(commandList, renders, camera);
            this.buildCommandBuffer();
            this.drawPending(commandList);
        } catch (RuntimeException | Error failure) {
            for (ChunkRegion<?> region : this.pendingBatches) {
                ChunkDrawCallBatcher batch = region.getDrawBatcher();
                if (batch.isBuilding()) {
                    batch.end();
                }
            }
            throw failure;
        } finally {
            this.pendingBatches.clear();
            this.regionCamera = null;
        }
    }

    private void drawPending(CommandList commandList) {
        if (this.pendingBatches.isEmpty()) {
            return;
        }

        if (this.indexedTerrain && this.activeMaxQuads > 0) {
            this.sharedQuadIndexBuffer.ensureCapacity(this.activeMaxQuads);
        }

        int targetUniformVer = this.uniformRingActive ? this.uniformRing.getVersion() : -2;
        boolean reboundUniform = false;
        for (ChunkRegion<?> region : this.pendingBatches) {
            if (region.getTessellation() == null || region.getBoundUniformVersion() != targetUniformVer) {
                if (!reboundUniform) {
                    commandList.unbindBuffer(GlBufferTarget.ARRAY_BUFFER);
                    reboundUniform = true;
                }
                if (region.getTessellation() != null) {
                    commandList.deleteTessellation(region.getTessellation());
                }
                region.setTessellation(this.createRegionTessellation(commandList, region.getBufferArena().getBuffer()));
                region.setBoundUniformVersion(targetUniformVer);
            }
        }

        this.commandRingActive = false;
        this.commandRingSliceOffset = 0L;
        ByteBuffer cmdData = this.commandClientBufferBuilder.getBuffer();
        int cmdBytes = cmdData.remaining();
        GlMutableBuffer tempCmd = null;
        if (this.commandRing != null && !this.commandRing.isFailed() && cmdBytes > 0) {
            ByteBuffer slice = this.commandRing.acquireSlice(cmdBytes);
            if (slice != null) {
                ByteBuffer cmdView = cmdData.duplicate();
                slice.put(cmdView);
                this.commandRingActive = true;
                this.commandRingSliceOffset = this.commandRing.getCurrentSliceOffset();
                commandList.unbindBuffer(GlBufferTarget.DRAW_INDIRECT_BUFFER);
                commandList.bindBuffer(GlBufferTarget.DRAW_INDIRECT_BUFFER, this.commandRing);
            }
        }
        if (!this.commandRingActive && this.commandBuffer != null) {
            commandList.bindBuffer(GlBufferTarget.DRAW_INDIRECT_BUFFER, this.commandBuffer);
            commandList.uploadData(this.commandBuffer, cmdData);
        } else if (!this.commandRingActive && this.commandRing != null && cmdBytes > 0 && !isWindowsIntelDriver()) {
            tempCmd = commandList.createMutableBuffer(GlBufferUsage.GL_STREAM_DRAW);
            commandList.bindBuffer(GlBufferTarget.DRAW_INDIRECT_BUFFER, tempCmd);
            commandList.uploadData(tempCmd, cmdData);
        }

        long pointer = this.commandRingActive ? this.commandRingSliceOffset : 0L;
        ByteBuffer pointerBuffer;
        int originalPointerBufferPos = 0;
        if (this.commandRingActive || this.commandBuffer != null || tempCmd != null) {
            pointerBuffer = null;
        } else {
            pointerBuffer = cmdData;
            originalPointerBufferPos = pointerBuffer.position();
        }

        try {
            for (ChunkRegion<?> region : this.pendingBatches) {
                ChunkDrawCallBatcher batch = region.getDrawBatcher();

                if (!batch.isEmpty()) {
                    try (DrawCommandList drawCommandList = commandList.beginTessellating(region.getTessellation())) {
                        if (this.indexedTerrain) {
                            if (pointerBuffer == null) {
                                drawCommandList.multiDrawElementsIndirect(GL11.GL_UNSIGNED_INT, pointer, batch.getCount(), 0);
                            } else {
                                drawCommandList.multiDrawElementsIndirect(GL11.GL_UNSIGNED_INT, pointerBuffer, batch.getCount(), 0);
                            }
                        } else if (pointerBuffer == null) {
                            drawCommandList.multiDrawArraysIndirect(pointer, batch.getCount(), 0 /* tightly packed */);
                        } else {
                            drawCommandList.multiDrawArraysIndirect(pointerBuffer, batch.getCount(), 0 /* tightly packed */);
                        }
                    }
                }

                if (pointerBuffer == null) {
                    pointer += batch.getArrayLength();
                } else {
                    pointerBuffer.position(pointerBuffer.position() + batch.getArrayLength());
                }
            }
        } finally {
            if (pointerBuffer != null) {
                pointerBuffer.position(originalPointerBufferPos);
            }
            if (this.commandRingActive) {
                commandList.unbindBuffer(GlBufferTarget.DRAW_INDIRECT_BUFFER);
                this.commandRing.signalSliceDrawn();
                this.commandRingActive = false;
            }
            if (this.uniformRingActive) {
                this.uniformRing.signalSliceDrawn();
                this.uniformRingActive = false;
            }
            if (tempCmd != null) {
                commandList.deleteBuffer(tempCmd);
            }
        }
    }

    private static final Comparator<ChunkRegion<?>> REGION_REVERSER = Comparator.<ChunkRegion<?>>comparingDouble(r -> r.camDistance).reversed();

    private void buildCommandBuffer() {
        this.commandClientBufferBuilder.begin();

        if(this.reverseRegions) {
            ChunkCameraContext camera = this.regionCamera;
            for (ChunkRegion<?> region : this.pendingBatches) {
                float x = camera.getChunkModelOffset(region.getCenterBlockX(), camera.x);
                float y = camera.getChunkModelOffset(region.getCenterBlockY(), camera.y);
                float z = camera.getChunkModelOffset(region.getCenterBlockZ(), camera.z);
                region.camDistance = x * x + y * y + z * z;
            }

            this.pendingBatches.sort(REGION_REVERSER);
        }

        for (ChunkRegion<?> region : this.pendingBatches) {
            ChunkDrawCallBatcher batcher = region.getDrawBatcher();
            batcher.end();

            this.commandClientBufferBuilder.pushCommandBuffer(batcher);
        }

        this.commandClientBufferBuilder.end();
    }

    private void setupUploadBatches(Iterator<ChunkBuildResult<MultidrawGraphicsState>> renders) {
        while (renders.hasNext()) {
            ChunkBuildResult<MultidrawGraphicsState> result = renders.next();
            
            if(result == null) {
                continue;
            }
            
            ChunkRenderContainer<MultidrawGraphicsState> render = result.render;

            ChunkRegion<MultidrawGraphicsState> region = this.bufferManager.getRegion(render.getChunkX(), render.getChunkY(), render.getChunkZ());

            if (region == null) {
                if (result.data.getMeshSize() <= 0) {
                    render.setData(result.data);
                    continue;
                }

                region = this.bufferManager.getOrCreateRegion(render.getChunkX(), render.getChunkY(), render.getChunkZ());
            }

            ObjectArrayList<ChunkBuildResult<MultidrawGraphicsState>> uploadQueue = region.getUploadQueue();

            if (uploadQueue.isEmpty()) {
                this.pendingUploads.enqueue(region);
            }

            uploadQueue.add(result);
        }
    }

    private void setupDrawBatches(CommandList commandList, ChunkRenderListIterator<MultidrawGraphicsState> it, ChunkCameraContext camera) {
        this.uniformBufferBuilder.reset();
        this.regionCamera = camera;
        this.activeMaxQuads = 0;
        this.activeUniformBaseInstance = 0;
        this.uniformRingActive = false;

        int drawCount = 0;

        while (it.hasNext()) {
            MultidrawGraphicsState state = it.getGraphicsState();
            int visible = it.getVisibleFaces();

            int index = drawCount++;
            float x = camera.getChunkModelOffset(state.getX(), camera.x);
            float y = camera.getChunkModelOffset(state.getY(), camera.y);
            float z = camera.getChunkModelOffset(state.getZ(), camera.z);

            this.uniformBufferBuilder.pushChunkDrawParams(x, y, z);

            ChunkRegion<MultidrawGraphicsState> region = state.getRegion();
            ChunkDrawCallBatcher batch = region.getDrawBatcher();

            if (!batch.isBuilding()) {
                batch.begin();

                this.pendingBatches.add(region);
            }

            int mask = 0b1;

            for (int i = 0; i < ModelQuadFacing.COUNT; i++) {
                if ((visible & mask) != 0) {
                    long part = state.getModelPart(i);
                    int vertCount = BufferSlice.unpackLength(part);
                    if (this.indexedTerrain) {
                        int quads = vertCount >>> 2;
                        if (quads > this.activeMaxQuads) {
                            this.activeMaxQuads = quads;
                        }
                    }

                    batch.addIndirectDrawCall(BufferSlice.unpackStart(part), vertCount, index, 1);
                }

                mask <<= 1;
            }

            it.advance();
        }

        if (drawCount == 0) {
            return;
        }

        ByteBuffer uniformData = this.uniformBufferBuilder.getBuffer();
        int uniformBytes = drawCount * 16;
        ByteBuffer uniformView = uniformData.duplicate();
        uniformView.position(0);
        uniformView.limit(uniformBytes);
        if (this.uniformRing != null && !this.uniformRing.isFailed() && uniformBytes > 0) {
            ByteBuffer slice = this.uniformRing.acquireSlice(uniformBytes);
            if (slice != null) {
                slice.put(uniformView);
                this.uniformRingActive = true;
                this.activeUniformBaseInstance = this.uniformRing.getCurrentSliceOffset() / 16;
                if (this.activeUniformBaseInstance != 0) {
                    // Patch baseInstance directly into each region's queued draw commands before buildCommandBuffer.
                    for (ChunkRegion<?> region : this.pendingBatches) {
                        ChunkDrawCallBatcher batch = region.getDrawBatcher();
                        int stride = batch.isIndexed() ? 20 : 16;
                        int baseOff = batch.isIndexed() ? 16 : 12;
                        ByteBuffer buf = batch.getBuffer();
                        for (int c = 0, n = batch.getCount(); c < n; c++) {
                            int off = c * stride + baseOff;
                            buf.putInt(off, buf.getInt(off) + this.activeUniformBaseInstance);
                        }
                    }
                }
                return;
            }
        }
        if (this.uniformBuffer == null) {
            this.uniformBuffer = commandList.createMutableBuffer(GlBufferUsage.GL_STREAM_DRAW);
        }
        commandList.uploadData(this.uniformBuffer, uniformView);
    }

    private static int getUploadQueuePayloadSize(List<ChunkBuildResult<MultidrawGraphicsState>> queue) {
        int size = 0;

        for (ChunkBuildResult<MultidrawGraphicsState> result : queue) {
            size += result.data.getMeshSize();
        }

        return size;
    }

    @Override
    public void delete() {
        super.delete();

        try (CommandList commands = RenderDevice.INSTANCE.createCommandList()) {
            if (this.uploadBuffer != null) {
                commands.deleteBuffer(this.uploadBuffer);
            }
            if (this.uniformBuffer != null) {
                commands.deleteBuffer(this.uniformBuffer);
            }
            if (this.commandBuffer != null) {
                commands.deleteBuffer(this.commandBuffer);
            }
        }

        if (this.staging != null) this.staging.dispose();
        if (this.uploadRing != null) {
            this.uploadRing.dispose();
        }
        if (this.uniformRing != null) {
            this.uniformRing.dispose();
        }
        if (this.commandRing != null) {
            this.commandRing.dispose();
        }
        if (this.sharedQuadIndexBuffer != null) {
            this.sharedQuadIndexBuffer.delete();
        }

        this.bufferManager.delete();

        this.commandClientBufferBuilder.delete();
        this.uniformBufferBuilder.delete();
    }

    @Override
    public Class<MultidrawGraphicsState> getGraphicsStateType() {
        return MultidrawGraphicsState.class;
    }

    public static boolean isSupported(boolean disableDriverBlacklist) {
        if (!disableDriverBlacklist && isKnownBrokenIntelDriver()) {
            return false;
        }

        return GlFunctions.isVertexArraySupported() &&
                GlFunctions.isBufferCopySupported() &&
                GlFunctions.isIndirectMultiDrawSupported() &&
                GlFunctions.isInstancedArraySupported();
    }

    // https://www.intel.com/content/www/us/en/support/articles/000005654/graphics.html
    private static final Pattern INTEL_BUILD_MATCHER = Pattern.compile("(\\d.\\d.\\d) - Build (\\d+).(\\d+).(\\d+).(\\d+)");

    private static final String INTEL_VENDOR_NAME = "Intel";

    /**
     * Determines whether or not the current OpenGL renderer is an integrated Intel GPU on Windows.
     * These drivers on Windows are known to fail when using command buffers.
     */
    private static boolean isWindowsIntelDriver() {
        // We only care about Windows
        // The open-source drivers on Linux are not known to have driver bugs with indirect command buffers
        if (Util.getOSType() != Util.EnumOS.WINDOWS) {
            return false;
        }

        // Check to see if the GPU vendor is Intel
        return Objects.equals(GlStateManager.glGetString(GL11.GL_VENDOR), INTEL_VENDOR_NAME);
    }

    /**
     * Determines whether or not the current OpenGL renderer is an old integrated Intel GPU (prior to Skylake/Gen8) on
     * Windows. These drivers on Windows are unsupported and known to create significant trouble with the multi-draw
     * renderer.
     */
    private static boolean isKnownBrokenIntelDriver() {
        if (!isWindowsIntelDriver()) {
            return false;
        }

        String version = GlStateManager.glGetString(GL11.GL_VERSION);

        // The returned version string may be null in the case of an error
        if (version == null) {
            return false;
        }

        Matcher matcher = INTEL_BUILD_MATCHER.matcher(version);

        // If the version pattern doesn't match, assume we're dealing with something special
        if (!matcher.matches()) {
            return false;
        }

        // Anything with a major build of >=100 is GPU Gen8 or newer
        // The fourth group is the major build number
        return Integer.parseInt(matcher.group(4)) < 100;
    }

    @Override
    public String getRendererName() {
        return this.indexedTerrain ? "Multidraw (Indexed)" : "Multidraw";
    }

    @Override
    public List<String> getDebugStrings() {
        List<String> list = new ArrayList<>();
        list.add(String.format("Active Buffers: %s", this.bufferManager.getAllocatedRegionCount()));
        String subMode = this.commandRing != null ? (TextFormatting.GREEN + "Persistent Ring")
                : (this.commandBuffer != null ? (TextFormatting.AQUA + "Buffer") : (TextFormatting.LIGHT_PURPLE + "Client Memory"));
        list.add(String.format("Submission Mode: %s", subMode));

        return list;
    }
}
