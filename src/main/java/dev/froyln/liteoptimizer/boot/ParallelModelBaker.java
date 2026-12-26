package dev.froyln.liteoptimizer.boot;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicReference;

import dev.froyln.liteoptimizer.memory.BakedQuadDedup;

/**
 * Chunked parallel indexed runner for {@code ModelBakery} baking on {@link BootScheduler}'s
 * bounded low-priority worker pool. Falls back cleanly to inline execution if rejected and
 * rethrows the first worker failure after all submitted chunks finish.
 */
public final class ParallelModelBaker {
    public interface IndexedTask {
        void run(int index);
    }

    private ParallelModelBaker() {
    }

    public static void runIndexed(int count, IndexedTask task) {
        if (count <= 0) {
            return;
        }
        if (count == 1) {
            task.run(0);
            return;
        }
        ThreadPoolExecutor pool = BootScheduler.getBootPool();
        int threads = Math.max(1, pool.getMaximumPoolSize());
        runIndexed(count, threads, pool, task);
    }

    public static void runIndexed(int count, int threads, Executor executor, final IndexedTask task) {
        if (count <= 0) {
            return;
        }
        if (count == 1 || threads <= 1 || executor == null) {
            for (int i = 0; i < count; i++) {
                task.run(i);
            }
            return;
        }
        int targetChunks = Math.max(1, threads * 4);
        int chunkSize = Math.max(1, Math.min(32, (count + targetChunks - 1) / targetChunks));
        int chunkCount = (count + chunkSize - 1) / chunkSize;
        if (chunkCount <= 1) {
            for (int i = 0; i < count; i++) {
                task.run(i);
            }
            return;
        }

        final CountDownLatch latch = new CountDownLatch(chunkCount);
        final AtomicReference<Throwable> firstError = new AtomicReference<Throwable>();
        final Object dedupScope = BakedQuadDedup.currentScope();
        int submitted = 0;
        boolean rejected = false;

        for (int c = 0; c < chunkCount; c++) {
            final int start = c * chunkSize;
            final int end = Math.min(count, start + chunkSize);
            if (rejected) {
                runRange(start, end, task, firstError, latch, dedupScope);
                continue;
            }
            try {
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        runRange(start, end, task, firstError, latch, dedupScope);
                    }
                });
                submitted++;
            } catch (RejectedExecutionException e) {
                rejected = true;
                runRange(start, end, task, firstError, latch, dedupScope);
            }
        }

        if (submitted > 0) {
            boolean interrupted = false;
            while (true) {
                try {
                    latch.await();
                    break;
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        Throwable error = firstError.get();
        if (error != null) {
            if (error instanceof RuntimeException) {
                throw (RuntimeException) error;
            }
            if (error instanceof Error) {
                throw (Error) error;
            }
            throw new RuntimeException(error);
        }
    }

    private static void runRange(int start, int end, IndexedTask task,
                                 AtomicReference<Throwable> firstError, CountDownLatch latch,
                                 Object dedupScope) {
        Object previousScope = dedupScope != null ? BakedQuadDedup.attachScope(dedupScope) : null;
        try {
            for (int i = start; i < end; i++) {
                if (firstError.get() != null) {
                    return;
                }
                task.run(i);
            }
        } catch (Throwable t) {
            firstError.compareAndSet(null, t);
        } finally {
            if (dedupScope != null) {
                BakedQuadDedup.detachScope(previousScope);
            }
            latch.countDown();
        }
    }
}
