package dev.froyln.liteoptimizer.mixin.world.blockpos_garbage;

import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import net.minecraft.world.WorldProvider;
import net.minecraft.world.chunk.Chunk;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Catalog row world/blockpos_garbage: eliminate neighbor/clamp BlockPos allocations in light lookups.
 */
@Mixin(World.class)
public abstract class WorldLightBlockPosMixin {
    @Shadow @Final public WorldProvider provider;
    @Shadow private int skylightSubtracted;

    @Shadow private boolean isValid(BlockPos pos) { throw new AssertionError(); }
    @Shadow public abstract boolean isBlockLoaded(BlockPos pos);
    @Shadow public abstract IBlockState getBlockState(BlockPos pos);
    @Shadow public abstract int getLightFor(EnumSkyBlock type, BlockPos pos);
    @Shadow public abstract Chunk getChunk(BlockPos pos);
    @Shadow public abstract int getLight(BlockPos pos, boolean checkNeighbors);

    @Inject(
        method = "getLightFromNeighborsFor(Lnet/minecraft/world/EnumSkyBlock;Lnet/minecraft/util/math/BlockPos;)I",
        at = @At("HEAD"),
        cancellable = true
    )
    private void liteoptimizer$getLightFromNeighborsForPooled(
            EnumSkyBlock type,
            BlockPos pos,
            CallbackInfoReturnable<Integer> cir) {
        if (!this.provider.hasSkyLight() && type == EnumSkyBlock.SKY) {
            cir.setReturnValue(0);
            return;
        }
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();
        if (y >= 0) {
            if (!this.isValid(pos) || !this.isBlockLoaded(pos)) {
                cir.setReturnValue(type.defaultLightValue);
                return;
            }
            if (!this.getBlockState(pos).useNeighborBrightness()) {
                cir.setReturnValue(this.getChunk(pos).getLightFor(type, pos));
                return;
            }
        }
        BlockPos.PooledMutableBlockPos mutable = BlockPos.PooledMutableBlockPos.retain(x, y < 0 ? 0 : y, z);
        try {
            if (!this.isValid(mutable) || !this.isBlockLoaded(mutable)) {
                cir.setReturnValue(type.defaultLightValue);
                return;
            }
            if (this.getBlockState(mutable).useNeighborBrightness()) {
                int bx = mutable.getX();
                int by = mutable.getY();
                int bz = mutable.getZ();
                int max = this.getLightFor(type, mutable.setPos(bx, by + 1, bz));
                int east = this.getLightFor(type, mutable.setPos(bx + 1, by, bz));
                if (east > max) {
                    max = east;
                }
                int west = this.getLightFor(type, mutable.setPos(bx - 1, by, bz));
                if (west > max) {
                    max = west;
                }
                int south = this.getLightFor(type, mutable.setPos(bx, by, bz + 1));
                if (south > max) {
                    max = south;
                }
                int north = this.getLightFor(type, mutable.setPos(bx, by, bz - 1));
                if (north > max) {
                    max = north;
                }
                cir.setReturnValue(max);
            } else {
                cir.setReturnValue(this.getChunk(mutable).getLightFor(type, mutable));
            }
        } finally {
            mutable.release();
        }
    }

    @Inject(
        method = "getLight(Lnet/minecraft/util/math/BlockPos;Z)I",
        at = @At("HEAD"),
        cancellable = true
    )
    private void liteoptimizer$getLightPooled(
            BlockPos pos,
            boolean checkNeighbors,
            CallbackInfoReturnable<Integer> cir) {
        int x = pos.getX();
        int z = pos.getZ();
        if (x < -30000000 || z < -30000000 || x >= 30000000 || z >= 30000000) {
            cir.setReturnValue(15);
            return;
        }
        int y = pos.getY();
        if (checkNeighbors && this.getBlockState(pos).useNeighborBrightness()) {
            BlockPos.PooledMutableBlockPos mutable = BlockPos.PooledMutableBlockPos.retain(x, y, z);
            try {
                int max = this.getLight(mutable.setPos(x, y + 1, z), false);
                int east = this.getLight(mutable.setPos(x + 1, y, z), false);
                if (east > max) {
                    max = east;
                }
                int west = this.getLight(mutable.setPos(x - 1, y, z), false);
                if (west > max) {
                    max = west;
                }
                int south = this.getLight(mutable.setPos(x, y, z + 1), false);
                if (south > max) {
                    max = south;
                }
                int north = this.getLight(mutable.setPos(x, y, z - 1), false);
                if (north > max) {
                    max = north;
                }
                cir.setReturnValue(max);
            } finally {
                mutable.release();
            }
            return;
        }
        if (y < 0) {
            cir.setReturnValue(0);
            return;
        }
        if (y >= 256) {
            BlockPos.PooledMutableBlockPos mutable = BlockPos.PooledMutableBlockPos.retain(x, 255, z);
            try {
                cir.setReturnValue(this.getChunk(mutable).getLightSubtracted(mutable, this.skylightSubtracted));
            } finally {
                mutable.release();
            }
        }
    }
}
