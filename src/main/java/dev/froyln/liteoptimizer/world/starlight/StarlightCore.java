package dev.froyln.liteoptimizer.world.starlight;

import java.util.Arrays;

/**
 * Pure-Java Starlight-inspired bucketed lighting solver operating on a local 5x5-chunk grid.
 * Uses 16-level descending buckets for both decrease and increase phases so every voxel is
 * processed in label-setting order with zero heap allocations after warmup.
 */
public final class StarlightCore {
    public static final int GRID_SIZE_XZ = 80;
    public static final int GRID_SIZE_Y = 256;

    private static final int LEVELS = 16;
    private static final int DIR_NONE = 6;
    private static final int[] DX = {-1, 1, 0, 0, 0, 0};
    private static final int[] DY = {0, 0, -1, 1, 0, 0};
    private static final int[] DZ = {0, 0, 0, 0, -1, 1};
    private static final int[] OPPOSITE = {1, 0, 3, 2, 5, 4};

    // Entry encoding (29 bits):
    //   bits  0..3  : light level (0..15)
    //   bits  4..10 : gx (0..79)
    //   bits 11..17 : gz (0..79)
    //   bits 18..25 : y  (0..255)
    //   bits 26..28 : incoming direction to skip (0..5), or 6 for none
    private static final int LEVEL_MASK = 0xF;
    private static final int COORD_MASK = 0x7F;
    private static final int Y_MASK = 0xFF;

    private final int[][] decreaseBuckets = new int[LEVELS][];
    private final int[] decreaseCounts = new int[LEVELS];
    private final int[][] increaseBuckets = new int[LEVELS][];
    private final int[] increaseCounts = new int[LEVELS];

    private int[] recheckEntries = new int[256];
    private int recheckCount;
    private int[] seedEntries = new int[64];
    private int seedCount;

    public StarlightCore() {
        for (int i = 0; i < LEVELS; i++) {
            this.decreaseBuckets[i] = new int[256];
            this.increaseBuckets[i] = new int[256];
        }
    }

    /**
     * Grid backend abstraction over a 5x5 chunk region (gx in [0..79], y in [0..255], gz in [0..79]).
     */
    public interface LightGrid {
        boolean isLoaded(int gx, int gz);

        int getLight(int gx, int y, int gz);

        void setLight(int gx, int y, int gz, int value);

        /**
         * Returns the vanilla 1.12.2 effective attenuation for neighbor propagation:
         * opacity >= 15 becomes 1 when the block emits light; opacity < 1 becomes 1.
         */
        int getEffectiveOpacity(int gx, int y, int gz);

        /**
         * Returns the block's intrinsic light source level before neighbor propagation:
         * for SKY, 15 iff {@code canSeeSky(gx, y, gz)}, else 0;
         * for BLOCK, emission if effectiveOpacity < 15, else 0.
         */
        int getBaseLight(int gx, int y, int gz, boolean sky);
    }

    public void reset() {
        for (int i = 0; i < LEVELS; i++) {
            this.decreaseCounts[i] = 0;
            this.increaseCounts[i] = 0;
        }
        this.recheckCount = 0;
        this.seedCount = 0;
    }

    public void queueSeed(int gx, int y, int gz) {
        if (gx < 0 || gx >= GRID_SIZE_XZ || gz < 0 || gz >= GRID_SIZE_XZ || y < 0 || y >= GRID_SIZE_Y) {
            return;
        }
        if (this.seedCount == this.seedEntries.length) {
            this.seedEntries = Arrays.copyOf(this.seedEntries, this.seedEntries.length << 1);
        }
        this.seedEntries[this.seedCount++] = pack(gx, y, gz, 0, DIR_NONE);
    }

    public void queueDecrease(int gx, int y, int gz, int oldLevel) {
        if (oldLevel <= 0 || gx < 0 || gx >= GRID_SIZE_XZ || gz < 0 || gz >= GRID_SIZE_XZ || y < 0 || y >= GRID_SIZE_Y) {
            return;
        }
        pushDecrease(pack(gx, y, gz, oldLevel, DIR_NONE), oldLevel);
    }

    public void queueIncrease(int gx, int y, int gz, int newLevel) {
        if (newLevel <= 0 || gx < 0 || gx >= GRID_SIZE_XZ || gz < 0 || gz >= GRID_SIZE_XZ || y < 0 || y >= GRID_SIZE_Y) {
            return;
        }
        pushRecheck(pack(gx, y, gz, newLevel, DIR_NONE));
    }

    /**
     * Propagates all queued seeds, decreases, and increases to fixed-point consistency.
     */
    public void propagate(LightGrid grid, boolean sky) {
        seedFromPositions(grid, sky);
        runDecrease(grid, sky);
        applyRechecks(grid);
        runIncrease(grid);
        reset();
    }

    private void seedFromPositions(LightGrid grid, boolean sky) {
        int count = this.seedCount;
        int[] seeds = this.seedEntries;
        for (int i = 0; i < count; i++) {
            int entry = seeds[i];
            int gx = (entry >>> 4) & COORD_MASK;
            int gz = (entry >>> 11) & COORD_MASK;
            int y = (entry >>> 18) & Y_MASK;
            if (!grid.isLoaded(gx, gz)) {
                continue;
            }
            int oldVal = grid.getLight(gx, y, gz);
            int selfBase = grid.getBaseLight(gx, y, gz, sky);
            int selfAtten = grid.getEffectiveOpacity(gx, y, gz);
            int expected = selfBase;
            if (selfAtten < 15 && expected < 14) {
                for (int d = 0; d < 6; d++) {
                    int ny = y + DY[d];
                    if (ny < 0 || ny >= GRID_SIZE_Y) {
                        continue;
                    }
                    int nx = gx + DX[d];
                    int nz = gz + DZ[d];
                    if (nx < 0 || nx >= GRID_SIZE_XZ || nz < 0 || nz >= GRID_SIZE_XZ || !grid.isLoaded(nx, nz)) {
                        continue;
                    }
                    int candidate = grid.getLight(nx, ny, nz) - selfAtten;
                    if (candidate > expected) {
                        expected = candidate;
                        if (expected >= 14) {
                            break;
                        }
                    }
                }
            }
            if (expected < oldVal) {
                grid.setLight(gx, y, gz, 0);
                pushDecrease(pack(gx, y, gz, oldVal, DIR_NONE), oldVal);
                if (selfBase > 0) {
                    pushRecheck(pack(gx, y, gz, selfBase, DIR_NONE));
                }
            } else if (expected > oldVal) {
                if (selfBase > oldVal) {
                    pushRecheck(pack(gx, y, gz, selfBase, DIR_NONE));
                }
                if (selfAtten < 15) {
                    for (int d = 0; d < 6; d++) {
                        int ny = y + DY[d];
                        if (ny < 0 || ny >= GRID_SIZE_Y) {
                            continue;
                        }
                        int nx = gx + DX[d];
                        int nz = gz + DZ[d];
                        if (nx < 0 || nx >= GRID_SIZE_XZ || nz < 0 || nz >= GRID_SIZE_XZ || !grid.isLoaded(nx, nz)) {
                            continue;
                        }
                        int nVal = grid.getLight(nx, ny, nz);
                        if (nVal - selfAtten > oldVal) {
                            pushRecheck(pack(nx, ny, nz, nVal, DIR_NONE));
                        }
                    }
                }
            }
        }
        this.seedCount = 0;
    }

    private void runDecrease(LightGrid grid, boolean sky) {
        for (int level = 15; level >= 1; level--) {
            while (this.decreaseCounts[level] > 0) {
                int entry = this.decreaseBuckets[level][--this.decreaseCounts[level]];
                int gx = (entry >>> 4) & COORD_MASK;
                int gz = (entry >>> 11) & COORD_MASK;
                int y = (entry >>> 18) & Y_MASK;
                int skipDir = (entry >>> 26) & 0x7;

                int selfBase = grid.getBaseLight(gx, y, gz, sky);
                if (selfBase > 0) {
                    pushRecheck(pack(gx, y, gz, selfBase, DIR_NONE));
                }

                for (int d = 0; d < 6; d++) {
                    if (d == skipDir) {
                        continue;
                    }
                    int ny = y + DY[d];
                    if (ny < 0 || ny >= GRID_SIZE_Y) {
                        continue;
                    }
                    int nx = gx + DX[d];
                    int nz = gz + DZ[d];
                    if (nx < 0 || nx >= GRID_SIZE_XZ || nz < 0 || nz >= GRID_SIZE_XZ || !grid.isLoaded(nx, nz)) {
                        continue;
                    }
                    int nVal = grid.getLight(nx, ny, nz);
                    if (nVal == 0) {
                        continue;
                    }
                    if (nVal < level) {
                        grid.setLight(nx, ny, nz, 0);
                        pushDecrease(pack(nx, ny, nz, nVal, OPPOSITE[d]), nVal);
                    } else if (nVal > 1) {
                        // Since buckets drain strictly 15 -> 1, nVal >= level survives decrease.
                        pushIncrease(pack(nx, ny, nz, nVal, DIR_NONE), nVal);
                    }
                }
            }
        }
    }

    private void applyRechecks(LightGrid grid) {
        int count = this.recheckCount;
        int[] entries = this.recheckEntries;
        for (int i = 0; i < count; i++) {
            int entry = entries[i];
            int gx = (entry >>> 4) & COORD_MASK;
            int gz = (entry >>> 11) & COORD_MASK;
            int y = (entry >>> 18) & Y_MASK;
            int level = entry & LEVEL_MASK;
            int cur = grid.getLight(gx, y, gz);
            if (level > cur) {
                grid.setLight(gx, y, gz, level);
                if (level > 1) {
                    pushIncrease(pack(gx, y, gz, level, DIR_NONE), level);
                }
            } else if (cur > 1) {
                pushIncrease(pack(gx, y, gz, cur, DIR_NONE), cur);
            }
        }
        this.recheckCount = 0;
    }

    private void runIncrease(LightGrid grid) {
        for (int level = 15; level >= 2; level--) {
            while (this.increaseCounts[level] > 0) {
                int entry = this.increaseBuckets[level][--this.increaseCounts[level]];
                int gx = (entry >>> 4) & COORD_MASK;
                int gz = (entry >>> 11) & COORD_MASK;
                int y = (entry >>> 18) & Y_MASK;
                int skipDir = (entry >>> 26) & 0x7;
                if (grid.getLight(gx, y, gz) != level) {
                    continue;
                }
                for (int d = 0; d < 6; d++) {
                    if (d == skipDir) {
                        continue;
                    }
                    int ny = y + DY[d];
                    if (ny < 0 || ny >= GRID_SIZE_Y) {
                        continue;
                    }
                    int nx = gx + DX[d];
                    int nz = gz + DZ[d];
                    if (nx < 0 || nx >= GRID_SIZE_XZ || nz < 0 || nz >= GRID_SIZE_XZ || !grid.isLoaded(nx, nz)) {
                        continue;
                    }
                    int nAtten = grid.getEffectiveOpacity(nx, ny, nz);
                    if (nAtten >= 15) {
                        continue;
                    }
                    int nextLevel = level - nAtten;
                    if (nextLevel <= 0) {
                        continue;
                    }
                    int nCur = grid.getLight(nx, ny, nz);
                    if (nextLevel > nCur) {
                        grid.setLight(nx, ny, nz, nextLevel);
                        if (nextLevel > 1) {
                            pushIncrease(pack(nx, ny, nz, nextLevel, OPPOSITE[d]), nextLevel);
                        }
                    }
                }
            }
        }
    }

    private void pushDecrease(int entry, int level) {
        int idx = this.decreaseCounts[level];
        int[] bucket = this.decreaseBuckets[level];
        if (idx == bucket.length) {
            bucket = Arrays.copyOf(bucket, bucket.length << 1);
            this.decreaseBuckets[level] = bucket;
        }
        bucket[idx] = entry;
        this.decreaseCounts[level] = idx + 1;
    }

    private void pushIncrease(int entry, int level) {
        int idx = this.increaseCounts[level];
        int[] bucket = this.increaseBuckets[level];
        if (idx == bucket.length) {
            bucket = Arrays.copyOf(bucket, bucket.length << 1);
            this.increaseBuckets[level] = bucket;
        }
        bucket[idx] = entry;
        this.increaseCounts[level] = idx + 1;
    }

    private void pushRecheck(int entry) {
        int idx = this.recheckCount;
        int[] arr = this.recheckEntries;
        if (idx == arr.length) {
            arr = Arrays.copyOf(arr, arr.length << 1);
            this.recheckEntries = arr;
        }
        arr[idx] = entry;
        this.recheckCount = idx + 1;
    }

    private static int pack(int gx, int y, int gz, int level, int skipDir) {
        return (level & LEVEL_MASK)
                | ((gx & COORD_MASK) << 4)
                | ((gz & COORD_MASK) << 11)
                | ((y & Y_MASK) << 18)
                | ((skipDir & 0x7) << 26);
    }

    /**
     * Checks whether a 2048-byte light nibble array contains any non-default light values.
     * For block light, default is 0x00; for sky light, uniform 0x00 (dark) or 0xFF (open sky)
     * matches vanilla client {@code canSeeSky} inference on empty sections.
     */
    public static boolean hasNonDefaultLight(byte[] blockLightData, byte[] skyLightData) {
        if (blockLightData != null) {
            for (int i = 0; i < blockLightData.length; i++) {
                if (blockLightData[i] != 0) {
                    return true;
                }
            }
        }
        if (skyLightData != null) {
            for (int i = 0; i < skyLightData.length; i++) {
                byte b = skyLightData[i];
                if (b != 0 && b != -1) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Adds a block to a section's dirty set: 16 bits per axis, holding the coordinates that changed. */
    static long addDirtyBlock(long dirty, int lx, int ly, int lz) {
        return dirty | 1L << lx | 1L << (16 + ly) | 1L << (32 + lz);
    }

    /** @param axis 0 = x, 1 = y, 2 = z */
    static int dirtyMin(long dirty, int axis) {
        return Long.numberOfTrailingZeros(dirty >>> (16 * axis) & 0xFFFFL);
    }

    static int dirtyMax(long dirty, int axis) {
        return 63 - Long.numberOfLeadingZeros(dirty >>> (16 * axis) & 0xFFFFL);
    }

    public static int getNibble(byte[] data, int x, int y, int z) {
        int idx = (y << 8) | (z << 4) | x;
        int b = data[idx >>> 1];
        return ((idx & 1) == 0 ? b : (b >>> 4)) & 0xF;
    }

    public static void setNibble(byte[] data, int x, int y, int z, int value) {
        int idx = (y << 8) | (z << 4) | x;
        int byteIdx = idx >>> 1;
        int cur = data[byteIdx];
        if ((idx & 1) == 0) {
            data[byteIdx] = (byte) ((cur & 0xF0) | (value & 0xF));
        } else {
            data[byteIdx] = (byte) ((cur & 0x0F) | ((value & 0xF) << 4));
        }
    }
}
