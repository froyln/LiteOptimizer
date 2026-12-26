package dev.froyln.liteoptimizer.mixin.world.fast_mob_spawning;

import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLiving;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.WorldEntitySpawner;
import net.minecraft.world.chunk.Chunk;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.world.ChunkPosSet;

/**
 * Replaces per-tick {@code HashSet<ChunkPos>} and {@code new ChunkPos} allocations in
 * {@link WorldEntitySpawner} with {@link ChunkPosSet} and pooled {@link BlockPos} checks without
 * cancelling {@code findChunksForSpawning} so {@code Kisde-Carpet}'s redirects remain compatible.
 */
@Mixin(WorldEntitySpawner.class)
public abstract class WorldEntitySpawnerMixin {
    @Shadow @Final @Mutable private Set<ChunkPos> eligibleChunksForSpawning;

    private ChunkPosSet liteoptimizer$chunkPosSet;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void liteoptimizer$initChunkPosSet(CallbackInfo ci) {
        this.liteoptimizer$chunkPosSet = new ChunkPosSet();
        this.eligibleChunksForSpawning = this.liteoptimizer$chunkPosSet;
    }

    @Redirect(
        method = "findChunksForSpawning",
        at = @At(value = "NEW", target = "net/minecraft/util/math/ChunkPos")
    )
    private ChunkPos liteoptimizer$internChunkPos(int x, int z) {
        return this.liteoptimizer$chunkPosSet.intern(x, z);
    }

    @Inject(method = "getRandomChunkPosition", at = @At("HEAD"), cancellable = true)
    private static void liteoptimizer$fastRandomChunkPosition(
            World worldIn,
            int x,
            int z,
            CallbackInfoReturnable<BlockPos> cir) {
        Chunk chunk = worldIn.getChunk(x, z);
        int i = x * 16 + worldIn.rand.nextInt(16);
        int j = z * 16 + worldIn.rand.nextInt(16);
        int k = MathHelper.roundUp(chunk.getHeightValue(i & 15, j & 15) + 1, 16);
        int l = worldIn.rand.nextInt(k > 0 ? k : chunk.getTopFilledSegment() + 16 - 1);
        cir.setReturnValue(new BlockPos(i, l, j));
    }

    @Inject(method = "canCreatureTypeSpawnAtLocation", at = @At("HEAD"), cancellable = true)
    private static void liteoptimizer$fastCanCreatureTypeSpawnAtLocation(
            EntityLiving.SpawnPlacementType spawnPlacementTypeIn,
            World worldIn,
            BlockPos pos,
            CallbackInfoReturnable<Boolean> cir) {
        if (!worldIn.getWorldBorder().contains(pos)) {
            cir.setReturnValue(false);
            return;
        }
        IBlockState state = worldIn.getBlockState(pos);
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();
        BlockPos.PooledMutableBlockPos mutable = BlockPos.PooledMutableBlockPos.retain(x, y - 1, z);
        try {
            if (spawnPlacementTypeIn == EntityLiving.SpawnPlacementType.IN_WATER) {
                boolean canSpawn = state.getMaterial() == Material.WATER
                        && worldIn.getBlockState(mutable).getMaterial() == Material.WATER
                        && !worldIn.getBlockState(mutable.setPos(x, y + 1, z)).isNormalCube();
                cir.setReturnValue(canSpawn);
                return;
            }
            IBlockState downState = worldIn.getBlockState(mutable);
            if (!downState.isTopSolid()) {
                cir.setReturnValue(false);
                return;
            }
            Block downBlock = downState.getBlock();
            boolean validGround = downBlock != Blocks.BEDROCK && downBlock != Blocks.BARRIER;
            boolean canSpawn = validGround
                    && WorldEntitySpawner.isValidEmptySpawnBlock(state)
                    && WorldEntitySpawner.isValidEmptySpawnBlock(worldIn.getBlockState(mutable.setPos(x, y + 1, z)));
            cir.setReturnValue(canSpawn);
        } finally {
            mutable.release();
        }
    }
}
