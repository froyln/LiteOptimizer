package dev.froyln.liteoptimizer.mixin.world.fast_villages_worldgen;

import dev.froyln.liteoptimizer.world.villages.FastIntCache;
import net.minecraft.world.gen.layer.IntCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Delegates {@link IntCache} to a lock-free, bounded {@link ThreadLocal} cache in
 * {@link FastIntCache}.
 */
@Mixin(IntCache.class)
public abstract class IntCacheFastMixin {
    /**
     * @author LiteOptimizer
     * @reason Mixin 0.7.5 emits an Object return instead of int[] for a cancellable callback.
     */
    @Overwrite
    public static int[] getIntCache(int size) {
        return FastIntCache.getIntCache(size);
    }

    @Inject(method = "resetIntCache", at = @At("HEAD"), cancellable = true)
    private static void liteoptimizer$resetThreadLocalIntCache(CallbackInfo ci) {
        FastIntCache.resetIntCache();
        ci.cancel();
    }

    @Inject(method = "getCacheSizes", at = @At("HEAD"), cancellable = true)
    private static void liteoptimizer$getThreadLocalCacheSizes(CallbackInfoReturnable<String> cir) {
        cir.setReturnValue(FastIntCache.getCacheSizes());
    }
}
