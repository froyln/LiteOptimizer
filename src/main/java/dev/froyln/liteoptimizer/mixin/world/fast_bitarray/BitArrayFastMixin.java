package dev.froyln.liteoptimizer.mixin.world.fast_bitarray;

import dev.froyln.liteoptimizer.world.chunk.FastBitArrayOps;
import net.minecraft.util.BitArray;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Replaces {@link BitArray#getAt(int)} and {@link BitArray#setAt(int, int)} with 4/8/16-bit
 * specialized fast paths and unsigned shifts without {@code Validate.inclusiveBetween} boxing.
 * Overwritten rather than injected: every block lookup ends here, and a cancellable callback would allocate
 * its info object and box the result on each call.
 */
@Mixin(BitArray.class)
public abstract class BitArrayFastMixin {
    @Shadow @Final private long[] longArray;
    @Shadow @Final private int bitsPerEntry;
    @Shadow @Final private long maxEntryValue;
    @Shadow @Final private int arraySize;

    /**
     * @author froyln
     * @reason avoid Validate and per-call allocation in the hottest block lookup
     */
    @Overwrite
    public int getAt(int index) {
        return FastBitArrayOps.getAt(this.longArray, this.bitsPerEntry, this.maxEntryValue, this.arraySize, index);
    }

    /**
     * @author froyln
     * @reason avoid Validate and per-call allocation
     */
    @Overwrite
    public void setAt(int index, int value) {
        FastBitArrayOps.setAt(this.longArray, this.bitsPerEntry, this.maxEntryValue, this.arraySize, index, value);
    }
}
