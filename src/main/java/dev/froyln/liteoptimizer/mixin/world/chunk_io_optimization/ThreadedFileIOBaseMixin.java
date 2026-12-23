package dev.froyln.liteoptimizer.mixin.world.chunk_io_optimization;

import java.util.List;

import dev.froyln.liteoptimizer.world.PendingChunkSaves;
import net.minecraft.world.storage.IThreadedFileIO;
import net.minecraft.world.storage.ThreadedFileIOBase;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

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
    @Shadow @Final private List<IThreadedFileIO> threadedIOQueue;
    @Shadow private volatile long writeQueuedCounter;

    /**
     * @author LiteOptimizer
     * @reason Make duplicate detection, accounting and insertion atomic with worker removal.
     */
    @Overwrite
    public void queueIO(IThreadedFileIO job) {
        synchronized (this.threadedIOQueue) {
            if (!this.threadedIOQueue.contains(job)) {
                this.writeQueuedCounter++;
                this.threadedIOQueue.add(job);
            }
        }
    }

    @Redirect(method = "processQueue", at = @At(value = "INVOKE", remap = false,
        target = "Ljava/util/List;remove(I)Ljava/lang/Object;"))
    private Object liteoptimizer$removeCompleted(List<IThreadedFileIO> queue, int index) {
        synchronized (queue) {
            IThreadedFileIO job = queue.remove(index);
            // A save can arrive after writeNextIO returned false but before this removal.
            // Requeue before vanilla increments savedIOCounter so waitForFinish keeps waiting.
            if (job instanceof PendingChunkSaves && ((PendingChunkSaves) job).liteoptimizer$hasPendingSaves()) {
                this.queueIO(job);
            }
            return job;
        }
    }

    @Redirect(
        method = "processQueue",
        at = @At(value = "INVOKE", target = "Ljava/lang/Thread;sleep(J)V", ordinal = 0)
    )
    private void liteoptimizer$noPerChunkIoSleep(long millis) {
        // File IO Thread already runs at MIN_PRIORITY; no artificial 10 ms delay per chunk.
    }
}
