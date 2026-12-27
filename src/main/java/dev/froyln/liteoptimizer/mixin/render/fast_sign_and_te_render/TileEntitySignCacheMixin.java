package dev.froyln.liteoptimizer.mixin.render.fast_sign_and_te_render;

import dev.froyln.liteoptimizer.render.sign.ISignTextCache;
import dev.froyln.liteoptimizer.render.sign.SignTextCache;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntitySign;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Stores cached formatted sign text on {@link TileEntitySign} and clears it whenever NBT updates.
 */
@Mixin(TileEntitySign.class)
public abstract class TileEntitySignCacheMixin implements ISignTextCache {
    @Unique
    private SignTextCache liteoptimizer$textCache;

    @Override
    public SignTextCache liteoptimizer$getTextCache() {
        return this.liteoptimizer$textCache;
    }

    @Override
    public void liteoptimizer$setTextCache(SignTextCache cache) {
        this.liteoptimizer$textCache = cache;
    }

    @Override
    public void liteoptimizer$invalidateTextCache() {
        this.liteoptimizer$textCache = null;
    }

    @Inject(method = "readFromNBT", at = @At("RETURN"))
    private void liteoptimizer$clearTextCacheOnNbt(NBTTagCompound compound, CallbackInfo ci) {
        this.liteoptimizer$textCache = null;
    }
}
