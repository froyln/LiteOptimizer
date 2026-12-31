package dev.froyln.liteoptimizer.mixin.memory.gpu_resource_cleanup;

import dev.froyln.liteoptimizer.memory.GpuResourceTracker;
import net.minecraft.client.renderer.GlStateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Texture IDs that change hands without their tracked owner knowing. */
@Mixin(GlStateManager.class)
public abstract class GlStateManagerIdMixin {
    @Inject(method = "deleteTexture", at = @At("HEAD"))
    private static void liteoptimizer$textureDeleted(int id, CallbackInfo ci) {
        GpuResourceTracker.forget(GpuResourceTracker.KIND_TEXTURE, id);
    }

    @Inject(method = "generateTexture", at = @At("RETURN"))
    private static void liteoptimizer$textureCreated(CallbackInfoReturnable<Integer> cir) {
        GpuResourceTracker.forget(GpuResourceTracker.KIND_TEXTURE, cir.getReturnValueI());
    }
}
