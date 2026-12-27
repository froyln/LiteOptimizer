package dev.froyln.liteoptimizer.world.portals;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.ChunkCache;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

/**
 * Per-thread pool of {@link ChunkCache} objects keyed by chunk footprint {@code (width, depth)}
 * to eliminate array churn during frequent {@code PathNavigate} searches. Pool slot ownership is
 * stored on each {@link IPooledChunkCache} instance so oversized, nested, or throwing calls never
 * corrupt a shared stack, and cleared on release so unloaded chunks and worlds are never retained.
 */
public final class PathChunkCachePool {
    private static final int MAX_DIM = 16;
    private static final int STRIDE = MAX_DIM + 1;

    private static final ThreadLocal<ChunkCache[]> LOCAL = new ThreadLocal<ChunkCache[]>() {
        @Override
        protected ChunkCache[] initialValue() {
            return new ChunkCache[STRIDE * STRIDE];
        }
    };

    private PathChunkCachePool() {
    }

    public static ChunkCache acquire(World world, BlockPos from, BlockPos to, int subIn) {
        int minCx = (from.getX() - subIn) >> 4;
        int minCz = (from.getZ() - subIn) >> 4;
        int maxCx = (to.getX() + subIn) >> 4;
        int maxCz = (to.getZ() + subIn) >> 4;
        int width = maxCx - minCx + 1;
        int depth = maxCz - minCz + 1;
        if (width < 1 || depth < 1 || width > MAX_DIM || depth > MAX_DIM) {
            return new ChunkCache(world, from, to, subIn);
        }
        ChunkCache[] slots = LOCAL.get();
        int slot = width * STRIDE + depth;
        ChunkCache cached = slots[slot];
        if (cached != null) {
            slots[slot] = null;
            ((IPooledChunkCache) cached).liteoptimizer$reinit(world, from, to, subIn);
        } else {
            cached = new ChunkCache(world, from, to, subIn);
        }
        ((IPooledChunkCache) cached).liteoptimizer$setPoolSlot(slot);
        return cached;
    }

    public static void release(IBlockAccess access) {
        if (!(access instanceof IPooledChunkCache)) {
            return;
        }
        IPooledChunkCache pooled = (IPooledChunkCache) access;
        int slot = pooled.liteoptimizer$getPoolSlot();
        if (slot < 0) {
            return;
        }
        pooled.liteoptimizer$setPoolSlot(-1);
        pooled.liteoptimizer$clear();
        ChunkCache[] slots = LOCAL.get();
        if (slot < slots.length && slots[slot] == null) {
            slots[slot] = (ChunkCache) access;
        }
    }
}
