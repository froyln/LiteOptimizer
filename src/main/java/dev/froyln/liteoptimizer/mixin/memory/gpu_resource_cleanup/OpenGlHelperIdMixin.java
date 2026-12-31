package dev.froyln.liteoptimizer.mixin.memory.gpu_resource_cleanup;

import dev.froyln.liteoptimizer.memory.GpuResourceTracker;
import net.minecraft.client.renderer.OpenGlHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Buffer IDs that change hands without their tracked owner knowing. */
@Mixin(OpenGlHelper.class)
public abstract class OpenGlHelperIdMixin {
    @Inject(method = "glDeleteBuffers", at = @At("HEAD"))
    private static void liteoptimizer$bufferDeleted(int id, CallbackInfo ci) {
        GpuResourceTracker.forget(GpuResourceTracker.KIND_VBO, id);
    }

    @Inject(method = "glGenBuffers", at = @At("RETURN"))
    private static void liteoptimizer$bufferCreated(CallbackInfoReturnable<Integer> cir) {
        GpuResourceTracker.forget(GpuResourceTracker.KIND_VBO, cir.getReturnValueI());
    }

    @Inject(method = "glDeleteFramebuffers", at = @At("HEAD"))
    private static void liteoptimizer$framebufferDeleted(int id, CallbackInfo ci) {
        GpuResourceTracker.forget(GpuResourceTracker.KIND_FBO, id);
    }

    @Inject(method = "glGenFramebuffers", at = @At("RETURN"))
    private static void liteoptimizer$framebufferCreated(CallbackInfoReturnable<Integer> cir) {
        GpuResourceTracker.forget(GpuResourceTracker.KIND_FBO, cir.getReturnValueI());
    }

    @Inject(method = "glDeleteRenderbuffers", at = @At("HEAD"))
    private static void liteoptimizer$renderbufferDeleted(int id, CallbackInfo ci) {
        GpuResourceTracker.forget(GpuResourceTracker.KIND_RBO, id);
    }

    @Inject(method = "glGenRenderbuffers", at = @At("RETURN"))
    private static void liteoptimizer$renderbufferCreated(CallbackInfoReturnable<Integer> cir) {
        GpuResourceTracker.forget(GpuResourceTracker.KIND_RBO, cir.getReturnValueI());
    }
}
