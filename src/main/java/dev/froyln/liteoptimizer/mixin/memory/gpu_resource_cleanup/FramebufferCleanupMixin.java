package dev.froyln.liteoptimizer.mixin.memory.gpu_resource_cleanup;

import net.minecraft.client.shader.Framebuffer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.memory.GpuResourceTracker;

/** Tracks FBO, color texture, and depth RBO handles on {@link Framebuffer} so leaks are reaped on GC. */
@Mixin(Framebuffer.class)
public abstract class FramebufferCleanupMixin {
    @Shadow
    public int framebufferObject;
    @Shadow
    public int framebufferTexture;
    @Shadow
    public int depthBuffer;

    private GpuResourceTracker.Handle liteoptimizer$fboHandle;
    private GpuResourceTracker.Handle liteoptimizer$texHandle;
    private GpuResourceTracker.Handle liteoptimizer$rboHandle;

    @Inject(method = "createFramebuffer", at = @At("RETURN"))
    private void liteoptimizer$trackFramebuffer(int width, int height, CallbackInfo ci) {
        GpuResourceTracker.cancel(this.liteoptimizer$fboHandle);
        GpuResourceTracker.cancel(this.liteoptimizer$texHandle);
        GpuResourceTracker.cancel(this.liteoptimizer$rboHandle);
        this.liteoptimizer$fboHandle = this.framebufferObject >= 0
            ? GpuResourceTracker.track(this, GpuResourceTracker.KIND_FBO, this.framebufferObject) : null;
        this.liteoptimizer$texHandle = this.framebufferTexture >= 0
            ? GpuResourceTracker.track(this, GpuResourceTracker.KIND_TEXTURE, this.framebufferTexture) : null;
        this.liteoptimizer$rboHandle = this.depthBuffer >= 0
            ? GpuResourceTracker.track(this, GpuResourceTracker.KIND_RBO, this.depthBuffer) : null;
    }

    @Inject(method = "deleteFramebuffer", at = @At("RETURN"))
    private void liteoptimizer$untrackFramebuffer(CallbackInfo ci) {
        // Vanilla leaves the IDs intact when FBO use is disabled.
        if (this.framebufferObject < 0) {
            GpuResourceTracker.cancel(this.liteoptimizer$fboHandle);
            this.liteoptimizer$fboHandle = null;
        }
        if (this.framebufferTexture < 0) {
            GpuResourceTracker.cancel(this.liteoptimizer$texHandle);
            this.liteoptimizer$texHandle = null;
        }
        if (this.depthBuffer < 0) {
            GpuResourceTracker.cancel(this.liteoptimizer$rboHandle);
            this.liteoptimizer$rboHandle = null;
        }
    }
}
