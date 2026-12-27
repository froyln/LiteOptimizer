package dev.froyln.liteoptimizer.world.portals;

import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.world.chunk.BlockStatePaletteHashMap;
import net.minecraft.world.chunk.BlockStatePaletteLinear;
import net.minecraft.world.chunk.IBlockStatePalette;

/** A negative result proves no packed ID in this section can resolve to a portal. */
public interface PortalPalette {
    boolean liteoptimizer$mayContainPortal();

    static boolean mayContainPortal(IBlockStatePalette palette, int bits) {
        if (bits < 4 || bits > 8 || palette == null) return true;
        if (palette.getClass() != BlockStatePaletteLinear.class
                && palette.getClass() != BlockStatePaletteHashMap.class) return true;
        // Inspect every addressable ID, including entries beyond holes in a packet palette.
        for (int id = 0; id < (1 << bits); id++) {
            IBlockState state = palette.getBlockState(id);
            if (state != null && state.getBlock() == Blocks.PORTAL) return true;
        }
        return false;
    }
}
