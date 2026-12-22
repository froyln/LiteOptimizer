package dev.froyln.liteoptimizer.mixin.memory.nbt_tag_pooling;

import net.minecraft.nbt.NBTTagByte;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Value tags are immutable outside package-private {@code read}; {@code copy()} can return {@code this}. */
@Mixin(NBTTagByte.class)
public abstract class NBTTagByteMixin {
    @Inject(method = "copy()Lnet/minecraft/nbt/NBTTagByte;", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$returnSelf(CallbackInfoReturnable<NBTTagByte> cir) {
        cir.setReturnValue((NBTTagByte) (Object) this);
    }
}
