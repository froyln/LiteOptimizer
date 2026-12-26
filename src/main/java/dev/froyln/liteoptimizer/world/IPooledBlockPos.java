package dev.froyln.liteoptimizer.world;

/**
 * Bridge interface implemented on {@code BlockPos.PooledMutableBlockPos} by
 * {@code world/blockpos_garbage} so {@link ThreadLocalBlockPosPool} avoids mixin cross-references.
 */
public interface IPooledBlockPos {
    boolean liteoptimizer$isReleased();
    void liteoptimizer$setReleased(boolean released);
}
