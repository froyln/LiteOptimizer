package dev.froyln.liteoptimizer.mixin.boot.smooth_boot_threads;

import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import dev.froyln.liteoptimizer.boot.BootScheduler;

/**
 * Caps vanilla chunk-batcher worker threads and lowers their priority (active when Sodium is off)
 * so chunk meshing cannot starve the OS or client thread.
 */
@Mixin(ChunkRenderDispatcher.class)
public abstract class ChunkRenderDispatcherThreadMixin {
    @Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Ljava/lang/Math;max(II)I", ordinal = 1))
    private int liteoptimizer$capChunkWorkerThreads(int a, int b) {
        return BootScheduler.computeChunkWorkerCount(Runtime.getRuntime().availableProcessors(), Math.max(a, b));
    }

    @Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Ljava/lang/Thread;start()V"))
    private void liteoptimizer$lowerChunkWorkerPriority(Thread thread) {
        thread.setPriority(BootScheduler.CHUNK_WORKER_PRIORITY);
        thread.start();
    }
}
