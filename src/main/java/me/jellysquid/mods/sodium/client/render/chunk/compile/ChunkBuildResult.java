package me.jellysquid.mods.sodium.client.render.chunk.compile;

import me.jellysquid.mods.sodium.client.render.chunk.ChunkGraphicsState;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkRenderContainer;
import me.jellysquid.mods.sodium.client.render.chunk.data.ChunkRenderData;
import me.jellysquid.mods.sodium.client.render.chunk.passes.BlockRenderPass;

/**
 * The result of a chunk rebuild task which contains any and all data that needs to be processed or uploaded on
 * the main thread. If a task is cancelled after finishing its work and not before the result is processed, the result
 * will instead be discarded.
 */
public class ChunkBuildResult<T extends ChunkGraphicsState> {
    public final ChunkRenderContainer<T> render;
    public final long revision;
    public final long layoutEpoch;
    public final ChunkRenderData data;
    public BlockRenderPass[] passesToUpload;

    public ChunkBuildResult(ChunkRenderContainer<T> render, long revision, ChunkRenderData data) {
        this(render, revision, data, 0L);
    }

    public ChunkBuildResult(ChunkRenderContainer<T> render, long revision, ChunkRenderData data, long layoutEpoch) {
        this.render = render;
        this.revision = revision;
        this.layoutEpoch = layoutEpoch;
        this.data = data;
        this.passesToUpload = BlockRenderPass.VALUES;
    }
}
