package dev.froyln.liteoptimizer.mixin.memory.nbt_tag_pooling;

import net.minecraft.nbt.NBTTagString;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** String tags are immutable outside package-private {@code read}; {@code copy()} can return {@code this}. */
@Mixin(NBTTagString.class)
public abstract class NBTTagStringMixin {
    @Inject(method = "copy()Lnet/minecraft/nbt/NBTTagString;", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$returnSelf(CallbackInfoReturnable<NBTTagString> cir) {
        cir.setReturnValue((NBTTagString) (Object) this);
    }
}
