package dev.froyln.liteoptimizer.world.chunk;

/** Implemented by {@code BlockStateContainer}; see {@link SectionRefCounts#count}. */
public interface CountedContainer {
    /** Returns the packed counts, or -1 when the packed data is not in vanilla's layout. */
    long liteoptimizer$countBlocks();
}
