package dev.froyln.liteoptimizer.render.particles;

import java.util.Arrays;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * Per-frame open-addressed light cache (linear probing, auto-growing) for particle rendering.
 *
 * <p>Within a single particle render pass ({@code renderLitParticles} / {@code renderParticles}),
 * {@link World} block states and light values are constant on the client, so
 * {@code world.isBlockLoaded(pos) ? world.getCombinedLight(pos, 0) : 0} is a pure function of
 * {@code (world, bx, by, bz)}. Before parallel vertex staging, the client thread warms this cache
 * and publishes an immutable {@link Snapshot} via {@link #beginParallelRead(World, int)} so worker
 * threads never touch {@link World}, {@code Chunk}, or modded lighting engines.</p>
 *
 * <p>Resetting between frames is O(1) via a generation counter bump (zero array clears and zero
 * heap allocations on the hot path).</p>
 */
public final class ParticleLightCache {
    private static final int INITIAL_TABLE_SIZE = 2048;

    private static final MainCache MAIN_CACHE = new MainCache();
    private static final ThreadLocal<BlockPos.MutableBlockPos> FALLBACK_POS = new ThreadLocal<BlockPos.MutableBlockPos>() {
        @Override
        protected BlockPos.MutableBlockPos initialValue() {
            return new BlockPos.MutableBlockPos();
        }
    };

    private static volatile World activeRenderWorld;
    private static volatile Thread passOwnerThread;
    private static volatile int activeFrameId;
    private static volatile Snapshot parallelSnapshot;

    private ParticleLightCache() {
    }

    /** Called on the render thread at the start of each particle render pass. */
    public static void beginPass(World world) {
        parallelSnapshot = null;
        activeRenderWorld = world;
        passOwnerThread = Thread.currentThread();
        int next = activeFrameId + 1;
        if (next == 0) {
            next = 1;
        }
        activeFrameId = next;
        MAIN_CACHE.sync(next);
    }

    /** Publishes an immutable read-only snapshot after client-thread pre-warming. */
    public static void beginParallelRead(World world, int frameId) {
        if (Thread.currentThread() == passOwnerThread && world == activeRenderWorld && frameId == activeFrameId) {
            parallelSnapshot = MAIN_CACHE.snapshot(world, frameId);
        }
    }

    /** Ends parallel read-only mode and drops the published snapshot. */
    public static void endParallelRead() {
        parallelSnapshot = null;
    }

    /** Called on the render thread at the end of a particle render pass or on world unload. */
    public static void endPass() {
        parallelSnapshot = null;
        activeRenderWorld = null;
        passOwnerThread = null;
    }

    /** Kept for compatibility; workers read the published immutable snapshot directly. */
    public static void syncWorker(World world, int frameId) {
    }

    public static int currentFrameId() {
        return activeFrameId;
    }

    /**
     * Parity-identical replacement for:
     * <pre>
     * BlockPos blockpos = new BlockPos(this.posX, this.posY, this.posZ);
     * return this.world.isBlockLoaded(blockpos) ? this.world.getCombinedLight(blockpos, 0) : 0;
     * </pre>
     */
    public static int getCombinedLight(World world, int bx, int by, int bz) {
        if (world == null) {
            return 0;
        }
        int frameId = activeFrameId;
        long key = packBlockPos(bx, by, bz);
        Snapshot snap = parallelSnapshot;
        if (snap != null && snap.world == world && snap.frameId == frameId) {
            int mask = snap.mask;
            int stamp = snap.stamp;
            int slot = mix(key) & mask;
            while (snap.stamps[slot] == stamp) {
                if (snap.keys[slot] == key) {
                    return snap.values[slot];
                }
                slot = (slot + 1) & mask;
            }
            if (Thread.currentThread() != passOwnerThread) {
                return 0;
            }
            BlockPos.MutableBlockPos pos = FALLBACK_POS.get().setPos(bx, by, bz);
            return world.isBlockLoaded(pos) ? world.getCombinedLight(pos, 0) : 0;
        }

        if (Thread.currentThread() == passOwnerThread && world == activeRenderWorld && frameId != 0) {
            if (MAIN_CACHE.frameId != frameId) {
                MAIN_CACHE.sync(frameId);
            }
            int mask = MAIN_CACHE.keys.length - 1;
            int stamp = MAIN_CACHE.stamp;
            int slot = mix(key) & mask;
            while (MAIN_CACHE.stamps[slot] == stamp) {
                if (MAIN_CACHE.keys[slot] == key) {
                    return MAIN_CACHE.values[slot];
                }
                slot = (slot + 1) & mask;
            }
            BlockPos.MutableBlockPos pos = MAIN_CACHE.scratchPos.setPos(bx, by, bz);
            int light = world.isBlockLoaded(pos) ? world.getCombinedLight(pos, 0) : 0;
            MAIN_CACHE.put(key, light);
            return light;
        }

        // Outside an active render pass: still avoid allocating BlockPos.
        BlockPos.MutableBlockPos pos = FALLBACK_POS.get().setPos(bx, by, bz);
        return world.isBlockLoaded(pos) ? world.getCombinedLight(pos, 0) : 0;
    }

    /** Matches vanilla {@link BlockPos#toLong()} bit layout for valid world coordinates. */
    static long packBlockPos(int x, int y, int z) {
        return (((long) x & 0x3FFFFFFL) << 38)
                | (((long) y & 0xFFFL) << 26)
                | ((long) z & 0x3FFFFFFL);
    }

    static int mix(long z) {
        z = (z ^ (z >>> 33)) * 0xff51afd7ed558ccdL;
        z = (z ^ (z >>> 33)) * 0xc4ceb9fe1a85ec53L;
        return (int) (z ^ (z >>> 33));
    }

    private static final class Snapshot {
        final World world;
        final int frameId;
        final long[] keys;
        final int[] values;
        final int[] stamps;
        final int mask;
        final int stamp;

        Snapshot(World world, int frameId, long[] keys, int[] values, int[] stamps, int stamp) {
            this.world = world;
            this.frameId = frameId;
            this.keys = keys;
            this.values = values;
            this.stamps = stamps;
            this.mask = keys.length - 1;
            this.stamp = stamp;
        }
    }

    private static final class MainCache {
        long[] keys = new long[INITIAL_TABLE_SIZE];
        int[] values = new int[INITIAL_TABLE_SIZE];
        int[] stamps = new int[INITIAL_TABLE_SIZE];
        final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();
        int frameId;
        int stamp;
        int size;

        void sync(int fid) {
            this.frameId = fid;
            this.size = 0;
            int nextStamp = this.stamp + 1;
            if (nextStamp == 0) {
                Arrays.fill(this.stamps, 0);
                nextStamp = 1;
            }
            this.stamp = nextStamp;
        }

        void put(long key, int value) {
            if ((this.size + 1) * 2 >= this.keys.length) {
                grow();
            }
            int mask = this.keys.length - 1;
            int curStamp = this.stamp;
            int slot = mix(key) & mask;
            while (this.stamps[slot] == curStamp) {
                if (this.keys[slot] == key) {
                    this.values[slot] = value;
                    return;
                }
                slot = (slot + 1) & mask;
            }
            this.keys[slot] = key;
            this.values[slot] = value;
            this.stamps[slot] = curStamp;
            this.size++;
        }

        private void grow() {
            int newCap = this.keys.length << 1;
            int newMask = newCap - 1;
            long[] newKeys = new long[newCap];
            int[] newValues = new int[newCap];
            int[] newStamps = new int[newCap];
            int curStamp = this.stamp;
            for (int i = 0; i < this.keys.length; i++) {
                if (this.stamps[i] != curStamp) {
                    continue;
                }
                long k = this.keys[i];
                int slot = mix(k) & newMask;
                while (newStamps[slot] == 1) {
                    slot = (slot + 1) & newMask;
                }
                newKeys[slot] = k;
                newValues[slot] = this.values[i];
                newStamps[slot] = 1;
            }
            this.keys = newKeys;
            this.values = newValues;
            this.stamps = newStamps;
            this.stamp = 1;
        }

        Snapshot snapshot(World world, int fid) {
            return new Snapshot(
                    world,
                    fid,
                    this.keys.clone(),
                    this.values.clone(),
                    this.stamps.clone(),
                    this.stamp);
        }
    }
}
