package me.jellysquid.mods.sodium.client.render.chunk.compile;

import dev.froyln.liteoptimizer.dev.VertexDump;
import dev.froyln.liteoptimizer.render.BlockEntityMesh;
import me.jellysquid.mods.sodium.client.gl.buffer.WorkerMeshStaging;
import me.jellysquid.mods.sodium.client.SodiumClientMod;
import me.jellysquid.mods.sodium.client.gl.buffer.VertexData;
import me.jellysquid.mods.sodium.client.gl.util.BufferSlice;
import me.jellysquid.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import me.jellysquid.mods.sodium.client.model.vertex.buffer.VertexBufferBuilder;
import me.jellysquid.mods.sodium.client.model.vertex.type.ChunkVertexType;
import me.jellysquid.mods.sodium.client.render.chunk.format.ModelVertexSink;
import me.jellysquid.mods.sodium.client.render.chunk.format.sfp.SFPModelVertexType;
import net.minecraft.block.state.IBlockState;
import me.jellysquid.mods.sodium.client.render.chunk.compile.buffers.BakedChunkModelBuffers;
import me.jellysquid.mods.sodium.client.render.chunk.compile.buffers.ChunkModelBuffers;
import me.jellysquid.mods.sodium.client.render.chunk.compile.buffers.ChunkModelVertexTransformer;
import me.jellysquid.mods.sodium.client.render.chunk.data.ChunkMeshData;
import me.jellysquid.mods.sodium.client.render.chunk.data.ChunkRenderData;
import me.jellysquid.mods.sodium.client.render.chunk.format.ChunkModelOffset;
import me.jellysquid.mods.sodium.client.render.chunk.passes.BlockRenderPass;
import me.jellysquid.mods.sodium.client.render.chunk.passes.BlockRenderPassManager;
import me.jellysquid.mods.sodium.client.util.BufferSizeUtil;
import me.jellysquid.mods.sodium.client.util.EnumUtil;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.util.BlockRenderLayer;

import java.nio.ByteBuffer;
import java.util.Map;

/**
 * A collection of temporary buffers for each worker thread which will be used to build chunk meshes for given render
 * passes. This makes a best-effort attempt to pick a suitable size for each scratch buffer, but will never try to
 * shrink a buffer.
 */
public class ChunkBuildBuffers {
    private final ChunkModelBuffers[] delegates;
    private ChunkModelBuffers blockEntities;

    public ChunkModelBuffers getBlockEntities() {
        return this.blockEntities;
    }
    private final VertexBufferBuilder[][] buffersByLayer;
    private final ChunkVertexType vertexType;
    private final SFPModelVertexType shaderVertexType;

    private final BlockRenderPassManager renderPassManager;
    private final ChunkModelOffset offset;
    private final WorkerMeshStaging staging;

    public ChunkBuildBuffers(ChunkVertexType vertexType, BlockRenderPassManager renderPassManager) {
        this(vertexType, renderPassManager, null);
    }

    public ChunkBuildBuffers(ChunkVertexType vertexType, BlockRenderPassManager renderPassManager, WorkerMeshStaging staging) {
        this.staging = staging;
        this.vertexType = vertexType;
        this.shaderVertexType = vertexType instanceof SFPModelVertexType && ((SFPModelVertexType) vertexType).hasBlockId()
                ? (SFPModelVertexType) vertexType : null;
        this.renderPassManager = renderPassManager;

        this.delegates = new ChunkModelBuffers[BlockRenderPass.COUNT];
        this.buffersByLayer = new VertexBufferBuilder[BlockRenderPass.COUNT][ModelQuadFacing.COUNT];

        this.offset = new ChunkModelOffset();

        for (BlockRenderLayer layer : EnumUtil.LAYERS) {
            int passId = this.renderPassManager.getRenderPassId(layer);

            VertexBufferBuilder[] buffers = this.buffersByLayer[passId];

            for (ModelQuadFacing facing : ModelQuadFacing.VALUES) {
                buffers[facing.ordinal()] = new VertexBufferBuilder(vertexType.getBufferVertexFormat(), BufferSizeUtil.BUFFER_SIZES.get(layer) / ModelQuadFacing.COUNT);
            }
        }
    }

    public void init(ChunkRenderData.Builder renderData) {
        for (int i = 0; i < this.buffersByLayer.length; i++) {
            ChunkModelVertexTransformer[] writers = new ChunkModelVertexTransformer[ModelQuadFacing.COUNT];

            for (ModelQuadFacing facing : ModelQuadFacing.VALUES) {
                VertexBufferBuilder buffer = this.buffersByLayer[i][facing.ordinal()];
                buffer.reset();
                boolean direct = SodiumClientMod.isDirectMemoryAccessEnabled();
                ModelVertexSink writer = this.shaderVertexType == null ? this.vertexType.createBufferWriter(buffer, direct)
                        : this.shaderVertexType.createBufferWriter(buffer, direct, this.offset);
                writers[facing.ordinal()] = new ChunkModelVertexTransformer(writer, this.offset);
            }

            // Keep separate face slices for static models without reordering ordinary terrain.
            if (BlockEntityMesh.ENABLED && i == this.renderPassManager.getRenderPassId(BlockRenderLayer.CUTOUT)) {
                this.blockEntities = new BakedChunkModelBuffers(writers.clone(), renderData);
            }

            // LiteOptimizer: without block-face culling every pass is one buffer in block order, as
            // vanilla's — the draw order decides z-fights between coplanar opaque quads, and the stable
            // back-to-front sort of the translucent pass breaks distance ties by input order
            if (!SodiumClientMod.options().advanced.useBlockFaceCulling
                    || (SodiumClientMod.options().advanced.translucencySorting && BlockRenderPass.VALUES[i].isTranslucent())) {
                java.util.Arrays.fill(writers, writers[ModelQuadFacing.UNASSIGNED.ordinal()]);
            }

            this.delegates[i] = new BakedChunkModelBuffers(writers, renderData);
        }
    }
    /** Drop job-specific builders and their tile entities while keeping reusable vertex storage. */
    public void releaseRenderData() {
        java.util.Arrays.fill(this.delegates, null);
        this.blockEntities = null;
    }


    /**
     * Return the {@link ChunkModelVertexTransformer} for the given {@link BlockRenderLayer} as mapped by the
     * {@link BlockRenderPassManager} for this render context.
     */
    public ChunkModelBuffers get(BlockRenderLayer layer) {
        return this.delegates[this.renderPassManager.getRenderPassId(layer)];
    }

    /**
     * Creates immutable baked chunk meshes from all non-empty scratch buffers and resets the state of all mesh
     * builders. This is used after all blocks have been rendered to pass the finished meshes over to the graphics card.
     */
    public ChunkMeshData createMesh(BlockRenderPass pass, float x, float y, float z, boolean sortTranslucent) {
        VertexBufferBuilder[] builders = this.buffersByLayer[pass.ordinal()];

        ChunkMeshData meshData = null;
        int bufferLen = 0;

        for (int facingId = 0; facingId < builders.length; facingId++) {
            VertexBufferBuilder builder = builders[facingId];

            if (builder == null || builder.isEmpty()) {
                continue;
            }

            int start = bufferLen;
            int size = builder.getSize();

            if(meshData == null) {
                meshData = new ChunkMeshData();
            }

            meshData.setModelSlice(ModelQuadFacing.VALUES[facingId], new BufferSlice(start, size));

            bufferLen += size;
        }

        if (bufferLen <= 0) {
            return null;
        }

        // Mapped ranges are write-only. Sorting, shader preprocessing and dumps all read CPU bytes.
        ByteBuffer buffer = this.staging != null && this.shaderVertexType == null && !pass.isTranslucent()
                && !VertexDump.ENABLED ? this.staging.reserve(meshData, bufferLen) : null;
        if (buffer == null) buffer = GLAllocation.createDirectByteBuffer(bufferLen);

        for (Map.Entry<ModelQuadFacing, BufferSlice> entry : meshData.getSlices()) {
            BufferSlice slice = entry.getValue();
            buffer.position(slice.start);

            VertexBufferBuilder builder = this.buffersByLayer[pass.ordinal()][entry.getKey().ordinal()];
            builder.copyInto(buffer);
        }

        buffer.flip();
        if (this.shaderVertexType != null) {
            this.shaderVertexType.writeQuadInputs(buffer);
        }

        if (sortTranslucent && pass.isTranslucent()) {
            ChunkBufferSorter.sortStandardFormat(vertexType, buffer, bufferLen, x, y, z);
        }

        meshData.setVertexData(new VertexData(buffer, this.vertexType.getCustomVertexFormat()));

        return meshData;
    }

    public void setBlockState(IBlockState state) {
        if (this.shaderVertexType != null) {
            this.offset.blockId = this.shaderVertexType.getBlockId(state);
        }
    }

    public BlockRenderLayer resolveBlockLayer(IBlockState state) {
        return this.vertexType instanceof SFPModelVertexType
                ? ((SFPModelVertexType) this.vertexType).getBlockLayer(state)
                : state.getBlock().getRenderLayer();
    }

    public long getLayoutEpoch() {
        return this.vertexType instanceof SFPModelVertexType
                ? ((SFPModelVertexType) this.vertexType).getLayoutEpoch() : 0L;
    }

    public void setRenderOffset(int x, int y, int z) {
        this.offset.set(x, y, z);
    }

    public void setRenderOffset(double x, double y, double z) {
        this.offset.set(x, y, z);
    }

    public ChunkVertexType getVertexType() {
        return this.vertexType;
    }
}
