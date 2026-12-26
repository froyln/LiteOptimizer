package dev.froyln.liteoptimizer.world;

import net.minecraft.util.math.BlockPos;

/**
 * Lock-free per-thread pool for {@link BlockPos.PooledMutableBlockPos}.
 *
 * Replaces vanilla's global {@code synchronized (POOL)} ArrayList with a fixed-capacity
 * thread-local stack while preserving double-release protection.
 */
public final class ThreadLocalBlockPosPool {
    private static final int CAPACITY = 100;

    private static final ThreadLocal<Pool> POOL = new ThreadLocal<Pool>() {
        @Override
        protected Pool initialValue() {
            return new Pool();
        }
    };

    private ThreadLocalBlockPosPool() {
    }

    public static BlockPos.PooledMutableBlockPos poll(int x, int y, int z) {
        Pool pool = POOL.get();
        if (pool.size <= 0) {
            return null;
        }
        int idx = --pool.size;
        BlockPos.PooledMutableBlockPos pos = pool.entries[idx];
        pool.entries[idx] = null;
        if (pos == null) {
            return null;
        }
        IPooledBlockPos tracked = (IPooledBlockPos) (Object) pos;
        tracked.liteoptimizer$setReleased(false);
        pos.setPos(x, y, z);
        return pos;
    }

    public static void release(BlockPos.PooledMutableBlockPos pos) {
        if (pos == null) {
            return;
        }
        IPooledBlockPos tracked = (IPooledBlockPos) (Object) pos;
        if (tracked.liteoptimizer$isReleased()) {
            return;
        }
        tracked.liteoptimizer$setReleased(true);
        Pool pool = POOL.get();
        if (pool.size < CAPACITY) {
            pool.entries[pool.size++] = pos;
        }
    }

    private static final class Pool {
        final BlockPos.PooledMutableBlockPos[] entries = new BlockPos.PooledMutableBlockPos[CAPACITY];
        int size;
    }
}
