package dev.froyln.liteoptimizer.mixin.world.fast_portals_pathcache;

import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.ChunkCache;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.world.portals.PathChunkCachePool;

/**
 * Borrows and releases pooled {@link ChunkCache} objects around mob pathfinding searches.
 */
@Mixin(PathNavigate.class)
public abstract class PathNavigatePoolMixin {
    @Redirect(
        method = "getPathToPos(Lnet/minecraft/util/math/BlockPos;)Lnet/minecraft/pathfinding/Path;",
        at = @At(value = "NEW", target = "net/minecraft/world/ChunkCache")
    )
    private ChunkCache liteoptimizer$acquireCacheForPos(World world, BlockPos from, BlockPos to, int subIn) {
        return PathChunkCachePool.acquire(world, from, to, subIn);
    }

    @Redirect(
        method = "getPathToEntityLiving(Lnet/minecraft/entity/Entity;)Lnet/minecraft/pathfinding/Path;",
        at = @At(value = "NEW", target = "net/minecraft/world/ChunkCache")
    )
    private ChunkCache liteoptimizer$acquireCacheForEntity(World world, BlockPos from, BlockPos to, int subIn) {
        return PathChunkCachePool.acquire(world, from, to, subIn);
    }

    @Inject(
        method = "getPathToPos(Lnet/minecraft/util/math/BlockPos;)Lnet/minecraft/pathfinding/Path;",
        at = @At("RETURN")
    )
    private void liteoptimizer$releaseCacheForPos(CallbackInfoReturnable<?> cir) {
        PathChunkCachePool.release();
    }

    @Inject(
        method = "getPathToEntityLiving(Lnet/minecraft/entity/Entity;)Lnet/minecraft/pathfinding/Path;",
        at = @At("RETURN")
    )
    private void liteoptimizer$releaseCacheForEntity(CallbackInfoReturnable<?> cir) {
        PathChunkCachePool.release();
    }
}
