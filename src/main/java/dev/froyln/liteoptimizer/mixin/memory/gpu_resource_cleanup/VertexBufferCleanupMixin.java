package dev.froyln.liteoptimizer.mixin.memory.gpu_resource_cleanup;

import net.minecraft.client.renderer.vertex.VertexBuffer;
import net.minecraft.client.renderer.vertex.VertexFormat;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.memory.GpuResourceTracker;

/** Tracks allocated GL VBO handles on {@link VertexBuffer} so orphaned buffers are reaped on GC. */
@Mixin(VertexBuffer.class)
public abstract class VertexBufferCleanupMixin {
    @Shadow
    private int glBufferId;

    private GpuResourceTracker.Handle liteoptimizer$vboHandle;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void liteoptimizer$trackVbo(VertexFormat format, CallbackInfo ci) {
        if (this.glBufferId >= 0) {
            this.liteoptimizer$vboHandle = GpuResourceTracker.track(this, GpuResourceTracker.KIND_VBO, this.glBufferId);
        }
    }

    @Inject(method = "deleteGlBuffers", at = @At("HEAD"))
    private void liteoptimizer$untrackVbo(CallbackInfo ci) {
        GpuResourceTracker.cancel(this.liteoptimizer$vboHandle);
        this.liteoptimizer$vboHandle = null;
    }
}
