package dev.froyln.liteoptimizer.mixin.memory.nbt_tag_pooling;

import net.minecraft.nbt.NBTTagDouble;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Value tags are immutable outside package-private {@code read}; {@code copy()} can return {@code this}. */
@Mixin(NBTTagDouble.class)
public abstract class NBTTagDoubleMixin {
    @Inject(method = "copy()Lnet/minecraft/nbt/NBTTagDouble;", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$returnSelf(CallbackInfoReturnable<NBTTagDouble> cir) {
        cir.setReturnValue((NBTTagDouble) (Object) this);
    }
}
