package dev.froyln.liteoptimizer.mixin.world.async_chunk_io_read;

import dev.froyln.liteoptimizer.world.IAnvilChunkPrefetchable;
import net.minecraft.world.chunk.storage.IChunkLoader;
import net.minecraft.world.gen.ChunkProviderServer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Exposes chunk-loader prefetching through {@link IAnvilChunkPrefetchable} without an accessor mixin. */
@Mixin(ChunkProviderServer.class)
public abstract class ChunkProviderPrefetchMixin implements IAnvilChunkPrefetchable {
    @Shadow @Final
    private IChunkLoader chunkLoader;

    @Override
    public void liteoptimizer$prefetchChunk(int chunkX, int chunkZ) {
        if (this.chunkLoader instanceof IAnvilChunkPrefetchable) {
            ((IAnvilChunkPrefetchable) this.chunkLoader).liteoptimizer$prefetchChunk(chunkX, chunkZ);
        }
    }
}
