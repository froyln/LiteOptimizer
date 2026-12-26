package dev.froyln.liteoptimizer.world.portals;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.ChunkCache;
import net.minecraft.world.World;

/**
 * Per-thread pool of {@link ChunkCache} objects keyed by chunk footprint {@code (width, depth)}
 * to eliminate array churn during frequent {@code PathNavigate} searches. Cleared on release so
 * unloaded chunks and worlds are never retained.
 */
public final class PathChunkCachePool {
    private static final int MAX_DIM = 16;
    private static final int STRIDE = MAX_DIM + 1;
    private static final int MAX_STACK = 4;

    private static final ThreadLocal<State> LOCAL = new ThreadLocal<State>() {
        @Override
        protected State initialValue() {
            return new State();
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
        State state = LOCAL.get();
        int slot = width * STRIDE + depth;
        ChunkCache cached = state.slots[slot];
        if (cached != null) {
            state.slots[slot] = null;
            ((IPooledChunkCache) cached).liteoptimizer$reinit(world, from, to, subIn);
        } else {
            cached = new ChunkCache(world, from, to, subIn);
        }
        if (state.top < MAX_STACK) {
            state.active[state.top] = cached;
            state.activeSlots[state.top] = slot;
            state.top++;
        }
        return cached;
    }

    public static void release() {
        State state = LOCAL.get();
        if (state.top <= 0) {
            return;
        }
        int idx = --state.top;
        ChunkCache cc = state.active[idx];
        int slot = state.activeSlots[idx];
        state.active[idx] = null;
        if (cc != null) {
            ((IPooledChunkCache) cc).liteoptimizer$clear();
            if (state.slots[slot] == null) {
                state.slots[slot] = cc;
            }
        }
    }

    private static final class State {
        final ChunkCache[] slots = new ChunkCache[STRIDE * STRIDE];
        final ChunkCache[] active = new ChunkCache[MAX_STACK];
        final int[] activeSlots = new int[MAX_STACK];
        int top;
    }
}
