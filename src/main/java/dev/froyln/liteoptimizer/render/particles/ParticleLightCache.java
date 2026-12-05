package dev.froyln.liteoptimizer.render.particles;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * Thread-local per-frame open-addressed light cache for particle rendering.
 *
 * <p>Within a single particle render pass ({@code renderLitParticles} / {@code renderParticles}),
 * {@link World} block states and light values are constant on the client, so
 * {@code world.isBlockLoaded(pos) ? world.getCombinedLight(pos, 0) : 0} is a pure function of
 * {@code (world, bx, by, bz)}. Caching it per block position eliminates both the per-particle
 * {@link BlockPos} allocation and redundant chunk/nibble light lookups when particles cluster.</p>
 *
 * <p>Resetting between frames is O(1) via a generation counter bump (zero array clears and zero
 * heap allocations on the hot path).</p>
 */
public final class ParticleLightCache {
    private static final int TABLE_SIZE = 2048;
    private static final int TABLE_MASK = TABLE_SIZE - 1;

    private static final ThreadLocal<Cache> LOCAL = new ThreadLocal<Cache>() {
        @Override
        protected Cache initialValue() {
            return new Cache();
        }
    };

    private static volatile World activeRenderWorld;
    private static volatile int activeFrameId;

    private ParticleLightCache() {
    }

    /** Called on the render thread at the start of each particle render pass. */
    public static void beginPass(World world) {
        activeRenderWorld = world;
        int next = activeFrameId + 1;
        if (next == 0) {
            next = 1;
        }
        activeFrameId = next;
        LOCAL.get().sync(next);
    }

    /** Called on the render thread at the end of a particle render pass or on world unload. */
    public static void endPass() {
        activeRenderWorld = null;
    }

    /** Called by worker threads at the start of a parallel render slice. */
    public static void syncWorker(World world, int frameId) {
        if (world == activeRenderWorld && frameId == activeFrameId) {
            LOCAL.get().sync(frameId);
        }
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
        Cache c = LOCAL.get();
        int frameId = activeFrameId;
        if (world == activeRenderWorld && frameId != 0) {
            if (c.frameId != frameId) {
                c.sync(frameId);
            }
            long key = packBlockPos(bx, by, bz);
            int slot = mix(key) & TABLE_MASK;
            int stamp = c.stamp;
            if (c.stamps[slot] == stamp && c.keys[slot] == key) {
                return c.values[slot];
            }
            BlockPos.MutableBlockPos pos = c.scratchPos.setPos(bx, by, bz);
            int light = world.isBlockLoaded(pos) ? world.getCombinedLight(pos, 0) : 0;
            c.keys[slot] = key;
            c.values[slot] = light;
            c.stamps[slot] = stamp;
            return light;
        }
        // Outside an active render pass: still avoid allocating BlockPos.
        BlockPos.MutableBlockPos pos = c.scratchPos.setPos(bx, by, bz);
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

    private static final class Cache {
        final long[] keys = new long[TABLE_SIZE];
        final int[] values = new int[TABLE_SIZE];
        final int[] stamps = new int[TABLE_SIZE];
        final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();
        int frameId;
        int stamp;

        void sync(int fid) {
            this.frameId = fid;
            int nextStamp = this.stamp + 1;
            if (nextStamp == 0) {
                java.util.Arrays.fill(this.stamps, 0);
                nextStamp = 1;
            }
            this.stamp = nextStamp;
        }
    }
}
