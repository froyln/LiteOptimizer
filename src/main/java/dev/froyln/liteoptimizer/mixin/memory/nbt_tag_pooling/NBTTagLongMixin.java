package dev.froyln.liteoptimizer.mixin.memory.nbt_tag_pooling;

import net.minecraft.nbt.NBTTagLong;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Value tags are immutable outside package-private {@code read}; {@code copy()} can return {@code this}. */
@Mixin(NBTTagLong.class)
public abstract class NBTTagLongMixin {
    @Inject(method = "copy()Lnet/minecraft/nbt/NBTTagLong;", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$returnSelf(CallbackInfoReturnable<NBTTagLong> cir) {
        cir.setReturnValue((NBTTagLong) (Object) this);
    }
}
