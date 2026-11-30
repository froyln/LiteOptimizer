package dev.froyln.liteoptimizer.mixin.memory.gpu_resource_cleanup;

import net.minecraft.client.renderer.texture.AbstractTexture;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.memory.GpuResourceTracker;

/** Tracks allocated GL texture IDs on {@link AbstractTexture} so orphaned textures are reaped on GC. */
@Mixin(AbstractTexture.class)
public abstract class AbstractTextureCleanupMixin {
    @Shadow
    protected int glTextureId;

    private GpuResourceTracker.Handle liteoptimizer$glHandle;
    private int liteoptimizer$trackedTexId = -1;

    @Inject(method = "getGlTextureId", at = @At("RETURN"))
    private void liteoptimizer$trackTexture(CallbackInfoReturnable<Integer> cir) {
        int id = cir.getReturnValueI();
        if (id >= 0 && id != this.liteoptimizer$trackedTexId) {
            GpuResourceTracker.cancel(this.liteoptimizer$glHandle);
            this.liteoptimizer$glHandle = GpuResourceTracker.track(this, GpuResourceTracker.KIND_TEXTURE, id);
            this.liteoptimizer$trackedTexId = id;
        }
    }

    @Inject(method = "deleteGlTexture", at = @At("HEAD"))
    private void liteoptimizer$untrackTexture(CallbackInfo ci) {
        GpuResourceTracker.cancel(this.liteoptimizer$glHandle);
        this.liteoptimizer$glHandle = null;
        this.liteoptimizer$trackedTexId = -1;
    }
}
