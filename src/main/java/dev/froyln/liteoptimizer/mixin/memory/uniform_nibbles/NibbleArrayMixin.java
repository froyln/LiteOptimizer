package dev.froyln.liteoptimizer.mixin.memory.uniform_nibbles;

import java.util.Arrays;
import net.minecraft.world.chunk.NibbleArray;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(NibbleArray.class)
public abstract class NibbleArrayMixin {
    @Unique private static final byte[] liteoptimizer$dark = new byte[2048];
    @Unique private static final byte[] liteoptimizer$bright = new byte[2048];
    static {
        Arrays.fill(liteoptimizer$bright, (byte) -1);
    }

    @Shadow @Final @Mutable private byte[] data;
    // Zero means externally owned. Otherwise store one plus the sum of the 4096 nibbles.
    @Unique private volatile int liteoptimizer$sum;

    @Inject(method = "<init>()V", at = @At("RETURN"))
    private void liteoptimizer$shareEmpty(CallbackInfo ci) {
        this.data = liteoptimizer$dark;
        this.liteoptimizer$sum = 1;
    }

    @Inject(method = "setIndex", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$write(int index, int value, CallbackInfo ci) {
        if (this.liteoptimizer$sum == 0) return;
        synchronized (this) {
            if (this.liteoptimizer$sum == 0) return;
            int offset = index >> 1;
            int shift = (index & 1) << 2;
            int old = this.data[offset] & 255;
            int delta = (value & 15) - ((old >> shift) & 15);
            if (delta != 0) {
                int sum = this.liteoptimizer$sum + delta;
                if (sum == 1) {
                    this.data = liteoptimizer$dark;
                } else if (sum == 1 + 4096 * 15) {
                    this.data = liteoptimizer$bright;
                } else {
                    liteoptimizer$detach();
                    this.data[offset] = (byte) (old + (delta << shift));
                }
                this.liteoptimizer$sum = sum;
            }
            ci.cancel();
        }
    }

    // Starlight, packet readers and mods may retain and mutate the returned array forever.
    @Inject(method = "getData", at = @At("HEAD"))
    private void liteoptimizer$expose(org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<byte[]> cir) {
        if (this.liteoptimizer$sum == 0) return;
        synchronized (this) {
            liteoptimizer$detach();
            this.liteoptimizer$sum = 0;
        }
    }

    @Unique
    private void liteoptimizer$detach() {
        if (this.data == liteoptimizer$dark || this.data == liteoptimizer$bright) {
            this.data = Arrays.copyOf(this.data, this.data.length);
        }
    }
}
