package dev.froyln.liteoptimizer.world.portals;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * Reuse hook for {@code net.minecraft.world.ChunkCache} instances pooled by {@link PathChunkCachePool}.
 */
public interface IPooledChunkCache {
    void liteoptimizer$reinit(World world, BlockPos from, BlockPos to, int subIn);

    void liteoptimizer$clear();

    int liteoptimizer$getPoolSlot();

    void liteoptimizer$setPoolSlot(int slot);
}
