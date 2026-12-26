package dev.froyln.liteoptimizer.world;

import java.util.Arrays;
import java.util.List;

import net.minecraft.server.management.PlayerChunkMapEntry;

/**
 * Replaces {@code Collections.sort} in {@code PlayerChunkMap.tick()} so each entry's
 * {@code getClosestPlayerDistance()} is evaluated once (O(N)) rather than on every comparison
 * (O(N log N)), sorted stably with reusable per-thread scratch arrays.
 */
public final class FastChunkTracking {
    private static final int INSERTION_THRESHOLD = 24;

    private static final ThreadLocal<SortBuffers> LOCAL = new ThreadLocal<SortBuffers>() {
        @Override
        protected SortBuffers initialValue() {
            return new SortBuffers();
        }
    };

    private FastChunkTracking() {
    }

    /**
     * Pure-Java stable sort ordering {@code items[0..n)} by ascending {@code keys[0..n)} using
     * {@link Double#compare(double, double)} (matching vanilla {@code ComparisonChain} semantics).
     */
    public static void sortByKeys(double[] keys, Object[] items, int n) {
        if (n <= 1) {
            return;
        }
        SortBuffers buf = LOCAL.get();
        buf.ensureCapacity(n);
        try {
            if (n <= INSERTION_THRESHOLD) {
                insertionSort(keys, items, 0, n);
                return;
            }
            double[] tmpKeys = buf.tmpKeys;
            Object[] tmpItems = buf.tmpItems;
            for (int lo = 0; lo < n; lo += INSERTION_THRESHOLD) {
                insertionSort(keys, items, lo, Math.min(lo + INSERTION_THRESHOLD, n));
            }
            for (int width = INSERTION_THRESHOLD; width < n; width <<= 1) {
                for (int lo = 0; lo < n; lo += width << 1) {
                    int mid = Math.min(lo + width, n);
                    int hi = Math.min(lo + (width << 1), n);
                    if (mid >= hi || Double.compare(keys[mid - 1], keys[mid]) <= 0) {
                        continue;
                    }
                    merge(keys, items, tmpKeys, tmpItems, lo, mid, hi);
                }
            }
        } finally {
            Arrays.fill(buf.tmpItems, 0, n, null);
        }
    }

    public static void sortEntriesByClosestPlayer(List<PlayerChunkMapEntry> entries) {
        int n = entries.size();
        if (n <= 1) {
            return;
        }
        SortBuffers buf = LOCAL.get();
        buf.ensureCapacity(n);
        double[] keys = buf.keys;
        Object[] items = buf.items;
        try {
            for (int i = 0; i < n; i++) {
                PlayerChunkMapEntry entry = entries.get(i);
                items[i] = entry;
                keys[i] = entry.getClosestPlayerDistance();
            }
            sortByKeys(keys, items, n);
            for (int i = 0; i < n; i++) {
                entries.set(i, (PlayerChunkMapEntry) items[i]);
            }
        } finally {
            Arrays.fill(items, 0, n, null);
        }
    }

    private static void insertionSort(double[] keys, Object[] items, int lo, int hi) {
        for (int i = lo + 1; i < hi; i++) {
            double k = keys[i];
            Object v = items[i];
            int j = i - 1;
            while (j >= lo && Double.compare(keys[j], k) > 0) {
                keys[j + 1] = keys[j];
                items[j + 1] = items[j];
                j--;
            }
            keys[j + 1] = k;
            items[j + 1] = v;
        }
    }

    private static void merge(
            double[] keys,
            Object[] items,
            double[] tmpKeys,
            Object[] tmpItems,
            int lo,
            int mid,
            int hi) {
        int leftLen = mid - lo;
        System.arraycopy(keys, lo, tmpKeys, lo, leftLen);
        System.arraycopy(items, lo, tmpItems, lo, leftLen);
        int i = lo;
        int j = mid;
        int dst = lo;
        while (i < mid && j < hi) {
            if (Double.compare(tmpKeys[i], keys[j]) <= 0) {
                keys[dst] = tmpKeys[i];
                items[dst] = tmpItems[i];
                i++;
            } else {
                keys[dst] = keys[j];
                items[dst] = items[j];
                j++;
            }
            dst++;
        }
        if (i < mid) {
            int rem = mid - i;
            System.arraycopy(tmpKeys, i, keys, dst, rem);
            System.arraycopy(tmpItems, i, items, dst, rem);
        }
    }

    private static final class SortBuffers {
        double[] keys = new double[256];
        Object[] items = new Object[256];
        double[] tmpKeys = new double[256];
        Object[] tmpItems = new Object[256];

        void ensureCapacity(int n) {
            if (this.keys.length >= n) {
                return;
            }
            int next = Math.max(n, this.keys.length << 1);
            this.keys = new double[next];
            this.items = new Object[next];
            this.tmpKeys = new double[next];
            this.tmpItems = new Object[next];
        }
    }
}
