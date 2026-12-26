package dev.froyln.liteoptimizer.world.starlight;

import java.util.Arrays;

/**
 * Deduplicating per-world queue that coalesces multi-block {@code checkLightFor} bursts
 * (explosions, flying machines, pistons, WorldEdit) into 5x5-chunk batches flushed before
 * light reads, chunk saves, packet serialization, or end-of-tick.
 */
public final class StarlightBatchQueue {
    public static final int AUTO_FLUSH_THRESHOLD = 2048;

    private final CoordQueue blockQueue = new CoordQueue();
    private final CoordQueue skyQueue = new CoordQueue();
    private int[] clusterXs = new int[256];
    private int[] clusterYs = new int[256];
    private int[] clusterZs = new int[256];
    private boolean[] consumed = new boolean[256];
    private boolean flushing;

    public interface ClusterConsumer {
        void accept(boolean sky, int centerChunkX, int centerChunkZ, int[] xs, int[] ys, int[] zs, int count);
    }

    public static long packPos(int x, int y, int z) {
        return (((long) (x & 0x3FFFFFF)) << 38) | (((long) (z & 0x3FFFFFF)) << 12) | ((long) (y & 0xFFF));
    }

    public static int unpackX(long packed) {
        return (int) (packed >> 38);
    }

    public static int unpackZ(long packed) {
        return (int) ((packed << 26) >> 38);
    }

    public static int unpackY(long packed) {
        return (int) (packed & 0xFFF);
    }

    public boolean enqueue(boolean sky, int x, int y, int z) {
        return (sky ? this.skyQueue : this.blockQueue).add(packPos(x, y, z));
    }

    public boolean hasPending() {
        return this.blockQueue.size > 0 || this.skyQueue.size > 0;
    }

    public int totalSize() {
        return this.blockQueue.size + this.skyQueue.size;
    }

    public int size(boolean sky) {
        return (sky ? this.skyQueue : this.blockQueue).size;
    }

    public boolean isFlushing() {
        return this.flushing;
    }

    public void clear() {
        this.blockQueue.clear();
        this.skyQueue.clear();
    }

    public void drain(ClusterConsumer consumer) {
        if (this.flushing || !hasPending()) {
            return;
        }
        this.flushing = true;
        try {
            drainQueue(this.skyQueue, true, consumer);
            drainQueue(this.blockQueue, false, consumer);
        } finally {
            this.blockQueue.clear();
            this.skyQueue.clear();
            this.flushing = false;
        }
    }

    private void drainQueue(CoordQueue q, boolean sky, ClusterConsumer consumer) {
        int n = q.size;
        if (n == 0) {
            return;
        }
        if (this.consumed.length < n) {
            this.consumed = new boolean[Math.max(n, this.consumed.length << 1)];
        } else {
            Arrays.fill(this.consumed, 0, n, false);
        }
        if (this.clusterXs.length < n) {
            int next = Math.max(n, this.clusterXs.length << 1);
            this.clusterXs = new int[next];
            this.clusterYs = new int[next];
            this.clusterZs = new int[next];
        }
        long[] entries = q.entries;
        for (int i = 0; i < n; i++) {
            if (this.consumed[i]) {
                continue;
            }
            long seed = entries[i];
            int cx = unpackX(seed) >> 4;
            int cz = unpackZ(seed) >> 4;
            int count = 0;
            for (int j = i; j < n; j++) {
                if (this.consumed[j]) {
                    continue;
                }
                long e = entries[j];
                int ex = unpackX(e);
                int ez = unpackZ(e);
                int ecx = ex >> 4;
                int ecz = ez >> 4;
                if (ecx >= cx - 1 && ecx <= cx + 1 && ecz >= cz - 1 && ecz <= cz + 1) {
                    this.consumed[j] = true;
                    this.clusterXs[count] = ex;
                    this.clusterYs[count] = unpackY(e);
                    this.clusterZs[count] = ez;
                    count++;
                }
            }
            consumer.accept(sky, cx, cz, this.clusterXs, this.clusterYs, this.clusterZs, count);
        }
    }

    private static final class CoordQueue {
        long[] entries = new long[256];
        long[] table = new long[512];
        boolean[] used = new boolean[512];
        int mask = 511;
        int size;
        int resizeThreshold = 307;

        boolean add(long key) {
            if (this.size >= this.resizeThreshold) {
                rehash(this.table.length << 1);
            }
            int slot = mix(key) & this.mask;
            while (this.used[slot]) {
                if (this.table[slot] == key) {
                    return false;
                }
                slot = (slot + 1) & this.mask;
            }
            this.used[slot] = true;
            this.table[slot] = key;
            if (this.size == this.entries.length) {
                this.entries = Arrays.copyOf(this.entries, this.entries.length << 1);
            }
            this.entries[this.size++] = key;
            return true;
        }

        void clear() {
            if (this.size == 0) {
                return;
            }
            Arrays.fill(this.used, false);
            this.size = 0;
        }

        private void rehash(int newCap) {
            long[] newTable = new long[newCap];
            boolean[] newUsed = new boolean[newCap];
            int newMask = newCap - 1;
            for (int i = 0; i < this.size; i++) {
                long k = this.entries[i];
                int slot = mix(k) & newMask;
                while (newUsed[slot]) {
                    slot = (slot + 1) & newMask;
                }
                newUsed[slot] = true;
                newTable[slot] = k;
            }
            this.table = newTable;
            this.used = newUsed;
            this.mask = newMask;
            this.resizeThreshold = (int) (newCap * 0.6F);
        }

        private static int mix(long k) {
            long h = k * 0x9E3779B97F4A7C15L;
            h ^= h >>> 32;
            return (int) (h ^ (h >>> 16));
        }
    }
}
