package dev.froyln.liteoptimizer.world;

import java.util.List;
import java.util.Set;

import com.google.common.collect.Sets;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.Explosion;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

/**
 * Precomputes the 1,352 explosion ray step vectors (exact IEEE-754 order matching vanilla
 * {@code Explosion.doExplosionA}) and caches blockstate, resistance, and last chunk lookups
 * within a single explosion while keeping identical RNG draw order and {@code HashSet} order.
 */
public final class FastExplosionRays {
    public static final int RAY_COUNT = 1352;
    private static final int CACHE_SIZE = 1024;
    private static final int CACHE_MASK = CACHE_SIZE - 1;
    private static final double STEP_SCALE = 0.30000001192092896D;
    private static final float RAY_DECAY = 0.22500001F;

    private static final double[] STEP_DX = new double[RAY_COUNT];
    private static final double[] STEP_DY = new double[RAY_COUNT];
    private static final double[] STEP_DZ = new double[RAY_COUNT];

    static {
        int idx = 0;
        for (int j = 0; j < 16; ++j) {
            for (int k = 0; k < 16; ++k) {
                for (int l = 0; l < 16; ++l) {
                    if (j == 0 || j == 15 || k == 0 || k == 15 || l == 0 || l == 15) {
                        double d0 = (double) ((float) j / 15.0F * 2.0F - 1.0F);
                        double d1 = (double) ((float) k / 15.0F * 2.0F - 1.0F);
                        double d2 = (double) ((float) l / 15.0F * 2.0F - 1.0F);
                        double d3 = Math.sqrt(d0 * d0 + d1 * d1 + d2 * d2);
                        d0 = d0 / d3;
                        d1 = d1 / d3;
                        d2 = d2 / d3;
                        STEP_DX[idx] = d0 * STEP_SCALE;
                        STEP_DY[idx] = d1 * STEP_SCALE;
                        STEP_DZ[idx] = d2 * STEP_SCALE;
                        idx++;
                    }
                }
            }
        }
    }

    private FastExplosionRays() {
    }

    public static void collectAffectedBlocks(Explosion explosion, World world, Entity exploder,
                                             double x, double y, double z, float size,
                                             List<BlockPos> outAffected) {
        Set<BlockPos> set = Sets.newHashSet();

        long[] cacheKeys = new long[CACHE_SIZE];
        IBlockState[] cacheStates = new IBlockState[CACHE_SIZE];
        float[] cacheAtten = new float[CACHE_SIZE];
        BlockPos[] cachePos = new BlockPos[CACHE_SIZE];
        boolean[] cacheAdded = new boolean[CACHE_SIZE];

        Chunk lastChunk = null;
        int lastChunkX = Integer.MIN_VALUE;
        int lastChunkZ = Integer.MIN_VALUE;
        IBlockState airState = Blocks.AIR.getDefaultState();

        for (int r = 0; r < RAY_COUNT; r++) {
            float f = size * (0.7F + world.rand.nextFloat() * 0.6F);
            double d4 = x;
            double d6 = y;
            double d8 = z;
            double sdx = STEP_DX[r];
            double sdy = STEP_DY[r];
            double sdz = STEP_DZ[r];

            int prevBx = Integer.MIN_VALUE;
            int prevBy = Integer.MIN_VALUE;
            int prevBz = Integer.MIN_VALUE;
            int prevSlot = -1;
            IBlockState prevState = null;
            float prevAtten = 0.0F;
            BlockPos prevPos = null;
            boolean prevAdded = false;

            for (; f > 0.0F; f -= RAY_DECAY) {
                int bx = MathHelper.floor(d4);
                int by = MathHelper.floor(d6);
                int bz = MathHelper.floor(d8);

                if (bx != prevBx || by != prevBy || bz != prevBz) {
                    if (by < 0 || by >= 256) {
                        prevSlot = -1;
                        prevState = airState;
                        prevAtten = 0.0F;
                        prevPos = new BlockPos(bx, by, bz);
                        prevAdded = false;
                    } else {
                        long key = (((long) bx & 0x3FFFFFFL) << 38) | (((long) by & 0xFFFL) << 26) | ((long) bz & 0x3FFFFFFL);
                        long h = key ^ (key >>> 33);
                        h *= 0xff51afd7ed558ccdL;
                        int slot = (int) (h >>> 54) & CACHE_MASK;

                        if (cacheStates[slot] != null && cacheKeys[slot] == key) {
                            prevSlot = slot;
                            prevState = cacheStates[slot];
                            prevAtten = cacheAtten[slot];
                            prevPos = cachePos[slot];
                            prevAdded = cacheAdded[slot];
                        } else {
                            int cx = bx >> 4;
                            int cz = bz >> 4;
                            if (lastChunk == null || cx != lastChunkX || cz != lastChunkZ) {
                                lastChunk = world.getChunk(cx, cz);
                                lastChunkX = cx;
                                lastChunkZ = cz;
                            }
                            IBlockState state = lastChunk.getBlockState(bx, by, bz);
                            BlockPos pos = new BlockPos(bx, by, bz);
                            float atten;
                            if (state.getMaterial() != Material.AIR) {
                                float res = exploder != null
                                        ? exploder.getExplosionResistance(explosion, world, pos, state)
                                        : state.getBlock().getExplosionResistance(null);
                                atten = (res + 0.3F) * 0.3F;
                            } else {
                                atten = 0.0F;
                            }
                            cacheKeys[slot] = key;
                            cacheStates[slot] = state;
                            cacheAtten[slot] = atten;
                            cachePos[slot] = pos;
                            cacheAdded[slot] = false;

                            prevSlot = slot;
                            prevState = state;
                            prevAtten = atten;
                            prevPos = pos;
                            prevAdded = false;
                        }
                    }
                    prevBx = bx;
                    prevBy = by;
                    prevBz = bz;
                }

                if (prevState.getMaterial() != Material.AIR) {
                    f -= prevAtten;
                }

                if (f > 0.0F && !prevAdded
                        && (exploder == null || exploder.canExplosionDestroyBlock(explosion, world, prevPos, prevState, f))) {
                    set.add(prevPos);
                    prevAdded = true;
                    if (prevSlot >= 0) {
                        cacheAdded[prevSlot] = true;
                    }
                }

                d4 += sdx;
                d6 += sdy;
                d8 += sdz;
            }
        }

        outAffected.addAll(set);
    }
}
