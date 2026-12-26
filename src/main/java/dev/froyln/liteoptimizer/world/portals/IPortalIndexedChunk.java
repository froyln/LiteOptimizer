package dev.froyln.liteoptimizer.world.portals;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;

/**
 * Per-chunk lazy Nether portal coordinate index accessed by {@link PortalBlockIndex}.
 */
public interface IPortalIndexedChunk {
    IntOpenHashSet liteoptimizer$getPortalBlocks();

    void liteoptimizer$setPortalBlocks(IntOpenHashSet set);

    boolean liteoptimizer$isPortalIndexed();

    void liteoptimizer$setPortalIndexed(boolean indexed);
}
