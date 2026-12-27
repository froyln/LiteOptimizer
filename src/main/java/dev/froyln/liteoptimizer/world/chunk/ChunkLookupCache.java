package dev.froyln.liteoptimizer.world.chunk;

import net.minecraft.world.chunk.Chunk;

/**
 * Helper for a 16-slot (4x4) direct-mapped last-chunk cache keyed by chunk coordinates.
 */
public final class ChunkLookupCache {
    public static final int SIZE = 16;

    private ChunkLookupCache() {
    }

    public static int slot(int x, int z) {
        return (x & 3) | ((z & 3) << 2);
    }

    public static Chunk get(Chunk[] cache, int x, int z) {
        Chunk chunk = cache[slot(x, z)];
        if (chunk != null && chunk.x == x && chunk.z == z && chunk.isLoaded()) {
            return chunk;
        }
        return null;
    }

    public static void put(Chunk[] cache, int x, int z, Chunk chunk) {
        if (chunk != null && chunk.isLoaded()) {
            cache[slot(x, z)] = chunk;
        }
    }

    public static void invalidate(Chunk[] cache, int x, int z) {
        cache[slot(x, z)] = null;
    }

    public static void clear(Chunk[] cache) {
        for (int i = 0; i < cache.length; i++) {
            cache[i] = null;
        }
    }
}
