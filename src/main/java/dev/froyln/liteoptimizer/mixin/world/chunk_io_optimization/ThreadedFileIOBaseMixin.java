package dev.froyln.liteoptimizer.mixin.world.chunk_io_optimization;

import net.minecraft.world.storage.ThreadedFileIOBase;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * C2ME-style I/O throttle removal: vanilla's {@code File IO Thread} (already running at
 * {@code Thread.MIN_PRIORITY}) sleeps 10 ms after every single chunk write, capping autosave
 * throughput to 100 chunks/s. Skip the per-chunk sleep while work is queued; keep the 25 ms idle
 * sleep when the queue is empty.
 */
@Mixin(ThreadedFileIOBase.class)
public abstract class ThreadedFileIOBaseMixin {
    @Redirect(
        method = "processQueue",
        at = @At(value = "INVOKE", target = "Ljava/lang/Thread;sleep(J)V", ordinal = 0)
    )
    private void liteoptimizer$noPerChunkIoSleep(long millis) {
        // File IO Thread already runs at MIN_PRIORITY; no artificial 10 ms delay per chunk.
    }
}
