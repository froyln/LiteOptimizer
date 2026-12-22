package dev.froyln.liteoptimizer.mixin.memory.nbt_tag_pooling;

import net.minecraft.nbt.NBTTagInt;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Value tags are immutable outside package-private {@code read}; {@code copy()} can return {@code this}. */
@Mixin(NBTTagInt.class)
public abstract class NBTTagIntMixin {
    @Inject(method = "copy()Lnet/minecraft/nbt/NBTTagInt;", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$returnSelf(CallbackInfoReturnable<NBTTagInt> cir) {
        cir.setReturnValue((NBTTagInt) (Object) this);
    }
}
