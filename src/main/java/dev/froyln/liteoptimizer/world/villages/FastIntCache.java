package dev.froyln.liteoptimizer.world.villages;

import java.util.ArrayList;
import java.util.List;

/**
 * Lock-free per-thread replacement for {@code net.minecraft.world.gen.layer.IntCache} with a
 * bounded free list for large arrays so biome queries never leak unbounded memory.
 */
public final class FastIntCache {
    public static final int MAX_FREE_LARGE = 64;
    public static final int MAX_FREE_SMALL = 256;

    private static final ThreadLocal<Pool> LOCAL = new ThreadLocal<Pool>() {
        @Override
        protected Pool initialValue() {
            return new Pool();
        }
    };

    private FastIntCache() {
    }

    public static int[] getIntCache(int size) {
        Pool pool = LOCAL.get();
        if (size <= 256) {
            int[] arr = pool.freeSmall.isEmpty()
                ? new int[256]
                : pool.freeSmall.remove(pool.freeSmall.size() - 1);
            pool.inUseSmall.add(arr);
            return arr;
        }
        if (size > pool.intCacheSize) {
            pool.intCacheSize = size;
            pool.freeLarge.clear();
            pool.inUseLarge.clear();
            int[] arr = new int[pool.intCacheSize];
            pool.inUseLarge.add(arr);
            return arr;
        }
        int[] arr = pool.freeLarge.isEmpty()
            ? new int[pool.intCacheSize]
            : pool.freeLarge.remove(pool.freeLarge.size() - 1);
        pool.inUseLarge.add(arr);
        return arr;
    }

    public static void resetIntCache() {
        Pool pool = LOCAL.get();
        moveWithCap(pool.inUseLarge, pool.freeLarge, MAX_FREE_LARGE);
        moveWithCap(pool.inUseSmall, pool.freeSmall, MAX_FREE_SMALL);
    }

    public static String getCacheSizes() {
        Pool pool = LOCAL.get();
        return "cache: " + pool.freeLarge.size()
            + ", tcache: " + pool.freeSmall.size()
            + ", allocated: " + pool.inUseLarge.size()
            + ", tallocated: " + pool.inUseSmall.size();
    }

    public static int freeLargeCountForTest() {
        return LOCAL.get().freeLarge.size();
    }

    public static int freeSmallCountForTest() {
        return LOCAL.get().freeSmall.size();
    }

    private static void moveWithCap(List<int[]> inUse, List<int[]> free, int cap) {
        int available = cap - free.size();
        if (available > 0) {
            int copy = Math.min(available, inUse.size());
            for (int i = 0; i < copy; i++) {
                free.add(inUse.get(i));
            }
        }
        inUse.clear();
    }

    private static final class Pool {
        int intCacheSize = 256;
        final List<int[]> freeSmall = new ArrayList<int[]>();
        final List<int[]> inUseSmall = new ArrayList<int[]>();
        final List<int[]> freeLarge = new ArrayList<int[]>();
        final List<int[]> inUseLarge = new ArrayList<int[]>();
    }
}
