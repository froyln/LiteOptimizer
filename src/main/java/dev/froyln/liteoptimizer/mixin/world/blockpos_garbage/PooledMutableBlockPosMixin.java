package dev.froyln.liteoptimizer.mixin.world.blockpos_garbage;

import net.minecraft.util.math.BlockPos;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.world.IPooledBlockPos;
import dev.froyln.liteoptimizer.world.ThreadLocalBlockPosPool;

/**
 * Catalog row world/blockpos_garbage: lock-free thread-local PooledMutableBlockPos pool.
 */
@Mixin(BlockPos.PooledMutableBlockPos.class)
public abstract class PooledMutableBlockPosMixin implements IPooledBlockPos {
    @Shadow private boolean released;

    @Override
    public boolean liteoptimizer$isReleased() {
        return this.released;
    }

    @Override
    public void liteoptimizer$setReleased(boolean released) {
        this.released = released;
    }

    @Inject(
        method = "retain(III)Lnet/minecraft/util/math/BlockPos$PooledMutableBlockPos;",
        at = @At("HEAD"),
        cancellable = true
    )
    private static void liteoptimizer$retainThreadLocal(
            int xIn,
            int yIn,
            int zIn,
            CallbackInfoReturnable<BlockPos.PooledMutableBlockPos> cir) {
        BlockPos.PooledMutableBlockPos pooled = ThreadLocalBlockPosPool.poll(xIn, yIn, zIn);
        if (pooled != null) {
            cir.setReturnValue(pooled);
        }
    }

    @Inject(method = "release()V", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$releaseThreadLocal(CallbackInfo ci) {
        ThreadLocalBlockPosPool.release((BlockPos.PooledMutableBlockPos) (Object) this);
        ci.cancel();
    }
}
