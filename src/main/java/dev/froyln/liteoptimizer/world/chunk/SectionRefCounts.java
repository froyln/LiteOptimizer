package dev.froyln.liteoptimizer.world.chunk;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.world.chunk.IBlockStatePalette;

/**
 * One pass over a section's packed block data for everything counted after a bulk write: vanilla's
 * non-air and randomly ticking blocks, plus water and lava. The client runs this on the render thread
 * for every section it receives. Neighbouring blocks are usually equal, so a state is only resolved
 * when the packed ID changes.
 */
public final class SectionRefCounts {
    private static final int SIZE = 4096;

    private SectionRefCounts() {
    }

    /** Returns the four counts packed as 16-bit fields: blocks, ticking, water, lava (lowest first). */
    public static long count(long[] data, int bits, IBlockStatePalette palette) {
        long mask = (1L << bits) - 1L;
        long total = 0L;
        long current = 0L;
        int lastId = -1;
        for (int i = 0; i < SIZE; i++) {
            int id = FastBitArrayOps.getAt(data, bits, mask, SIZE, i);
            if (id != lastId) {
                lastId = id;
                current = contribution(palette.getBlockState(id));
            }
            total += current;
        }
        return total;
    }

    private static long contribution(IBlockState state) {
        if (state == null) {
            return 0L; // BlockStateContainer.get answers air for an unmapped ID
        }
        long value = 0L;
        Block block = state.getBlock();
        if (block != Blocks.AIR) {
            value = block.getTickRandomly() ? 0x10001L : 1L;
        }
        Material material = state.getMaterial();
        if (material == Material.WATER) {
            value |= 1L << 32;
        } else if (material == Material.LAVA) {
            value |= 1L << 48;
        }
        return value;
    }
}
