package me.jellysquid.mods.sodium.client.render.chunk.tasks;

import me.jellysquid.mods.sodium.client.gl.buffer.VertexData;
import me.jellysquid.mods.sodium.client.gl.util.BufferSlice;
import me.jellysquid.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkGraphicsState;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkRenderContainer;
import me.jellysquid.mods.sodium.client.render.chunk.compile.ChunkBufferSorter;
import me.jellysquid.mods.sodium.client.render.chunk.compile.ChunkBuildBuffers;
import me.jellysquid.mods.sodium.client.render.chunk.compile.ChunkBuildResult;
import me.jellysquid.mods.sodium.client.render.chunk.data.ChunkMeshData;
import me.jellysquid.mods.sodium.client.render.chunk.data.ChunkRenderData;
import me.jellysquid.mods.sodium.client.render.chunk.passes.BlockRenderPass;
import me.jellysquid.mods.sodium.client.render.pipeline.context.ChunkRenderCacheLocal;
import me.jellysquid.mods.sodium.client.util.task.CancellationSource;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

/**
 * Handles sorting translucency data in built chunks.
 */
public class ChunkRenderTranslucencySortTask<T extends ChunkGraphicsState> extends ChunkRenderBuildTask<T> {
    private static final BlockRenderPass[] TRANSLUCENT_PASSES = Arrays.stream(BlockRenderPass.VALUES).filter(BlockRenderPass::isTranslucent).toArray(BlockRenderPass[]::new);

    private static final BlockRenderPass[] NO_PASSES = new BlockRenderPass[0];

    private final ChunkRenderContainer<T> render;
    private final long revision;
    private final BlockPos offset;
    private final Vec3d camera;
    private final ChunkRenderData snapshotData;
    private final Map<BlockRenderPass, ByteBuffer> snapshotBuffers;

    public ChunkRenderTranslucencySortTask(ChunkRenderContainer<T> render, long revision, BlockPos offset, Vec3d camera) {
        this.render = render;
        this.revision = revision;
        this.offset = offset;
        this.camera = camera;
        this.snapshotData = render.getData();

        if (!this.snapshotData.isEmpty()) {
            EnumMap<BlockRenderPass, ByteBuffer> buffers = new EnumMap<>(BlockRenderPass.class);
            for (BlockRenderPass pass : TRANSLUCENT_PASSES) {
                ChunkGraphicsState state = render.getGraphicsState(pass);
                if (state == null) {
                    continue;
                }
                ByteBuffer translucencyData = state.getTranslucencyData();
                if (translucencyData == null || this.snapshotData.getMesh(pass) == null) {
                    continue;
                }
                ByteBuffer dup = translucencyData.duplicate();
                dup.clear();
                buffers.put(pass, dup);
            }
            this.snapshotBuffers = buffers;
        } else {
            this.snapshotBuffers = Collections.emptyMap();
        }
    }


    @Override
    public ChunkBuildResult<T> performBuild(ChunkRenderCacheLocal cache, ChunkBuildBuffers buffers, CancellationSource cancellationSource) {
        ChunkRenderData data = this.snapshotData;

        Map<BlockRenderPass, ChunkMeshData> replacementMeshes;

        if (!data.isEmpty() && !this.snapshotBuffers.isEmpty()) {
            replacementMeshes = new HashMap<>();
            for (Map.Entry<BlockRenderPass, ByteBuffer> bufEntry : this.snapshotBuffers.entrySet()) {
                BlockRenderPass pass = bufEntry.getKey();
                ByteBuffer translucencyData = bufEntry.getValue();
                ChunkMeshData translucentMesh = data.getMesh(pass);
                if (translucentMesh == null) {
                    continue;
                }

                // Make a private copy of the snapshotted translucency data to sort
                ByteBuffer sortedData = GLAllocation.createDirectByteBuffer(translucencyData.capacity());
                ByteBuffer src = translucencyData.duplicate();
                src.clear();
                sortedData.put(src);
                sortedData.flip();

                // Sort it and create the new mesh only when quad ordering actually changed
                boolean changed = ChunkBufferSorter.sortStandardFormat(
                        buffers.getVertexType(),
                        sortedData,
                        sortedData.capacity(),
                        (float) (camera.x - offset.getX()),
                        (float) (camera.y - offset.getY()),
                        (float) (camera.z - offset.getZ())
                );
                if (!changed) {
                    continue;
                }
                ChunkMeshData newMesh = new ChunkMeshData();
                newMesh.setVertexData(new VertexData(sortedData, buffers.getVertexType().getCustomVertexFormat()));
                for (Map.Entry<ModelQuadFacing, BufferSlice> entry : translucentMesh.getSlices()) {
                    newMesh.setModelSlice(entry.getKey(), entry.getValue());
                }
                replacementMeshes.put(pass, newMesh);
            }
        } else {
            replacementMeshes = Collections.emptyMap();
        }

        ChunkBuildResult<T> result = new ChunkBuildResult<>(this.render, this.revision, data.copyAndReplaceMesh(replacementMeshes), buffers.getLayoutEpoch());
        result.passesToUpload = replacementMeshes.keySet().toArray(NO_PASSES);
        return result;
    }

    @Override
    public void releaseResources() {

    }
}
