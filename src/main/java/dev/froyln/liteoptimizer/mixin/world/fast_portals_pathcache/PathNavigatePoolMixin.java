package dev.froyln.liteoptimizer.mixin.world.fast_portals_pathcache;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathFinder;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.ChunkCache;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import dev.froyln.liteoptimizer.world.portals.PathChunkCachePool;

/**
 * Borrows and deterministically releases pooled {@link ChunkCache} objects around mob pathfinding
 * searches using {@code try/finally} so exceptions and nested/oversized calls never leak or
 * misalign the pool.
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

    @Redirect(
        method = "getPathToPos(Lnet/minecraft/util/math/BlockPos;)Lnet/minecraft/pathfinding/Path;",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/pathfinding/PathFinder;findPath(Lnet/minecraft/world/IBlockAccess;Lnet/minecraft/entity/EntityLiving;Lnet/minecraft/util/math/BlockPos;F)Lnet/minecraft/pathfinding/Path;"
        )
    )
    private Path liteoptimizer$findPathAndReleaseForPos(
        PathFinder finder,
        IBlockAccess worldIn,
        EntityLiving entityIn,
        BlockPos targetPos,
        float maxDistance
    ) {
        try {
            return finder.findPath(worldIn, entityIn, targetPos, maxDistance);
        } finally {
            PathChunkCachePool.release(worldIn);
        }
    }

    @Redirect(
        method = "getPathToEntityLiving(Lnet/minecraft/entity/Entity;)Lnet/minecraft/pathfinding/Path;",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/pathfinding/PathFinder;findPath(Lnet/minecraft/world/IBlockAccess;Lnet/minecraft/entity/EntityLiving;Lnet/minecraft/entity/Entity;F)Lnet/minecraft/pathfinding/Path;"
        )
    )
    private Path liteoptimizer$findPathAndReleaseForEntity(
        PathFinder finder,
        IBlockAccess worldIn,
        EntityLiving entityIn,
        Entity targetEntity,
        float maxDistance
    ) {
        try {
            return finder.findPath(worldIn, entityIn, targetEntity, maxDistance);
        } finally {
            PathChunkCachePool.release(worldIn);
        }
    }
}
