package dev.froyln.liteoptimizer.mixin.world.fast_villages_worldgen;

import dev.froyln.liteoptimizer.world.villages.FastIntCache;
import net.minecraft.world.gen.layer.IntCache;
import org.spongepowered.asm.mixin.Mixin;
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
    @Inject(method = "getIntCache", at = @At("HEAD"), cancellable = true)
    private static void liteoptimizer$getThreadLocalIntCache(int size, CallbackInfoReturnable<int[]> cir) {
        cir.setReturnValue(FastIntCache.getIntCache(size));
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
