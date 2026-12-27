package dev.froyln.liteoptimizer.world;

/** Implemented by {@code AnvilChunkLoaderReadMixin} to trigger async chunk decompression. */
public interface IAnvilChunkPrefetchable {
    void liteoptimizer$prefetchChunk(int chunkX, int chunkZ);
}
