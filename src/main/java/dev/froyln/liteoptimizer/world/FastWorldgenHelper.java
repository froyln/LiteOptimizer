package dev.froyln.liteoptimizer.world;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;

/**
 * Pure-Java bit-identical helpers for {@code GenLayerZoom}, {@code GenLayerVoronoiZoom}, and
 * {@code MapGenCaves}/{@code MapGenRavine} carving loops.
 */
public final class FastWorldgenHelper {
    private FastWorldgenHelper() {
    }

    /**
     * Exact parity replacement for {@code GenLayer.selectModeOrRandom(a, b, c, d)} avoiding
     * {@code new int[4]} allocation. {@code randomPick} is only evaluated if needed.
     */
    public static int selectMode(int a, int b, int c, int d, int randomPickIndexOrFallback, boolean[] usedFallback) {
        if (b == c && c == d) return b;
        if (a == b && a == c) return a;
        if (a == b && a == d) return a;
        if (a == c && a == d) return a;
        if (a == b && c != d) return a;
        if (a == c && b != d) return a;
        if (a == d && b != c) return a;
        if (b == c && a != d) return b;
        if (b == d && a != c) return b;
        if (c == d && a != b) return c;
        usedFallback[0] = true;
        return randomPickIndexOrFallback;
    }

    /** Pure-Java mode check returning {@code true} and setting {@code out[0]} if a unique mode exists. */
    public static boolean trySelectMode(int a, int b, int c, int d, int[] out) {
        if (b == c && c == d) { out[0] = b; return true; }
        if (a == b && a == c) { out[0] = a; return true; }
        if (a == b && a == d) { out[0] = a; return true; }
        if (a == c && a == d) { out[0] = a; return true; }
        if (a == b && c != d) { out[0] = a; return true; }
        if (a == c && b != d) { out[0] = a; return true; }
        if (a == d && b != c) { out[0] = a; return true; }
        if (b == c && a != d) { out[0] = b; return true; }
        if (b == d && a != c) { out[0] = b; return true; }
        if (c == d && a != b) { out[0] = c; return true; }
        return false;
    }

    /** Exact parity replacement for {@code MapGenCaves.canReplaceBlock(state, up)}. */
    public static boolean isCaveReplaceableBlock(IBlockState state, IBlockState above) {
        Block b = state.getBlock();
        if (b == Blocks.STONE || b == Blocks.DIRT || b == Blocks.GRASS
                || b == Blocks.HARDENED_CLAY || b == Blocks.STAINED_HARDENED_CLAY
                || b == Blocks.SANDSTONE || b == Blocks.RED_SANDSTONE
                || b == Blocks.MYCELIUM || b == Blocks.SNOW_LAYER) {
            return true;
        }
        return (b == Blocks.SAND || b == Blocks.GRAVEL) && above.getMaterial() != Material.WATER;
    }

    /** Exact parity helper matching {@code GenLayerVoronoiZoom}'s per-pixel winner selection. */
    public static int pickVoronoiCorner(
            double d0, double d1, double d2, double d3,
            int c0, int c1, int c2, int c3) {
        if (d0 < d1 && d0 < d2 && d0 < d3) {
            return c0;
        } else if (d1 < d0 && d1 < d2 && d1 < d3) {
            return c1;
        } else if (d2 < d0 && d2 < d1 && d2 < d3) {
            return c2;
        }
        return c3;
    }
}
