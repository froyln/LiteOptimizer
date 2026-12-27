package dev.froyln.liteoptimizer.world.villages;

/**
 * Duck interface on {@code ChunkPrimer} exposing its backing array and reset hook for pooling.
 */
public interface IChunkPrimerData {
    char[] liteoptimizer$getData();

    void liteoptimizer$reset();
}
