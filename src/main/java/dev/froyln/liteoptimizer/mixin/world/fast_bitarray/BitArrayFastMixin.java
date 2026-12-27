package dev.froyln.liteoptimizer.mixin.world.fast_bitarray;

import dev.froyln.liteoptimizer.world.chunk.FastBitArrayOps;
import net.minecraft.util.BitArray;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Replaces {@link BitArray#getAt(int)} and {@link BitArray#setAt(int, int)} with 4/8/16-bit
 * specialized fast paths and unsigned shifts without {@code Validate.inclusiveBetween} boxing.
 */
@Mixin(BitArray.class)
public abstract class BitArrayFastMixin {
    @Shadow @Final private long[] longArray;
    @Shadow @Final private int bitsPerEntry;
    @Shadow @Final private long maxEntryValue;
    @Shadow @Final private int arraySize;

    @Inject(method = "getAt", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastGetAt(int index, CallbackInfoReturnable<Integer> cir) {
        cir.setReturnValue(Integer.valueOf(FastBitArrayOps.getAt(this.longArray, this.bitsPerEntry, this.maxEntryValue, this.arraySize, index)));
    }

    @Inject(method = "setAt", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastSetAt(int index, int value, CallbackInfo ci) {
        FastBitArrayOps.setAt(this.longArray, this.bitsPerEntry, this.maxEntryValue, this.arraySize, index, value);
        ci.cancel();
    }
}
