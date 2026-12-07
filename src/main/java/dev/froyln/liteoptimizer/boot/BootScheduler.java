package dev.froyln.liteoptimizer.boot;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Smooth-Boot-style thread priority and bounded concurrency scheduler.
 *
 * <p>Lowers startup thread priority during boot so the OS compositor, cursor, and background apps
 * stay responsive, caps worker pool sizes to limit CPU contention, and
 * restores the client thread to normal priority once startup completes.
 */
public final class BootScheduler {
    /** Priority for the startup thread and boot worker pool (above idle, below normal). */
    public static final int BOOT_THREAD_PRIORITY = Math.min(Thread.NORM_PRIORITY, Thread.MIN_PRIORITY + 1);

    /** Priority for chunk meshing workers (below normal client/OS priority). */
    public static final int CHUNK_WORKER_PRIORITY = Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 2);

    private static final AtomicInteger WORKER_ID = new AtomicInteger(1);

    private static int savedClientPriority = Thread.NORM_PRIORITY;
    private static boolean bootPriorityActive;
    private static ThreadPoolExecutor bootPool;

    private BootScheduler() {
    }

    /** Lowers the current thread's priority for startup work. Idempotent until {@link #exitBootPriority()}. */
    public static synchronized void enterBootPriority() {
        if (bootPriorityActive) {
            return;
        }
        Thread current = Thread.currentThread();
        savedClientPriority = current.getPriority();
        if (savedClientPriority > BOOT_THREAD_PRIORITY) {
            current.setPriority(BOOT_THREAD_PRIORITY);
        }
        bootPriorityActive = true;
    }

    /** Restores the client thread's priority once startup finishes. */
    public static synchronized void exitBootPriority() {
        if (!bootPriorityActive) {
            return;
        }
        Thread.currentThread().setPriority(savedClientPriority);
        bootPriorityActive = false;
    }

    /**
     * Bounded worker count for parallel boot tasks (e.g. texture preloading): always leaves at
     * least half of the machine's logical threads free for the OS, compositor, JIT, and GC.
     */
    public static int computeBootWorkerCount(int availableProcessors) {
        if (availableProcessors <= 2) {
            return 1;
        }
        int half = availableProcessors / 2;
        return Math.min(4, Math.max(2, half));
    }

    /**
     * Bounded worker count for vanilla {@code ChunkRenderDispatcher}: never exceeds vanilla's
     * memory-clamped count and preserves background meshing when vanilla allows it on 2+ CPUs.
     */
    public static int computeChunkWorkerCount(int availableProcessors, int vanillaCount) {
        if (vanillaCount <= 1 || availableProcessors <= 1) {
            return 1;
        }
        // The dispatcher only creates background workers when the count exceeds one.
        int cap = Math.max(2, Math.min(10, Math.max(availableProcessors / 3, availableProcessors - 6)));
        return Math.min(vanillaCount, cap);
    }

    /**
     * Returns a shared, bounded, low-priority daemon pool for boot / resource-reload tasks.
     * Core threads time out after 15 seconds of inactivity so idle reloads hold zero threads.
     */
    public static synchronized ThreadPoolExecutor getBootPool() {
        if (bootPool == null || bootPool.isShutdown()) {
            int threads = computeBootWorkerCount(Runtime.getRuntime().availableProcessors());
            ThreadPoolExecutor pool = new ThreadPoolExecutor(
                threads,
                threads,
                15L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<Runnable>(),
                new ThreadFactory() {
                    @Override
                    public Thread newThread(Runnable r) {
                        Thread t = new Thread(r, "LiteOptimizer Boot Worker #" + WORKER_ID.getAndIncrement());
                        t.setDaemon(true);
                        t.setPriority(BOOT_THREAD_PRIORITY);
                        return t;
                    }
                }
            );
            pool.allowCoreThreadTimeOut(true);
            bootPool = pool;
        }
        return bootPool;
    }

    /** Shuts down the boot worker pool cleanly (used by self-check or shutdown). */
    public static synchronized void shutdownBootPool() {
        if (bootPool != null) {
            bootPool.shutdown();
            bootPool = null;
        }
    }

    /** Pure-Java self-check: {@code javac -d /tmp/boot BootScheduler.java && java -ea -cp /tmp/boot dev.froyln.liteoptimizer.boot.BootScheduler}. */
    public static void main(String[] args) throws Exception {
        assert computeBootWorkerCount(1) == 1 : "1 core";
        assert computeBootWorkerCount(2) == 1 : "2 cores";
        assert computeBootWorkerCount(4) == 2 : "4 cores";
        assert computeBootWorkerCount(6) == 3 : "6 cores";
        assert computeBootWorkerCount(8) == 4 : "8 cores";
        assert computeBootWorkerCount(12) == 4 : "12 cores capped at 4";
        assert computeBootWorkerCount(32) == 4 : "32 cores capped at 4";

        assert computeChunkWorkerCount(1, 1) == 1;
        assert computeChunkWorkerCount(1, 2) == 1 : "one logical CPU";
        assert computeChunkWorkerCount(12, 1) == 1 : "preserve vanilla single-worker mode";
        StringBuilder unexpectedCounts = new StringBuilder();
        for (int processors = 2; processors <= 5; processors++) {
            assert computeChunkWorkerCount(processors, 1) == 1 : "preserve memory-limited single-worker mode";
            int count = computeChunkWorkerCount(processors, processors);
            if (count != 2) {
                unexpectedCounts.append(" ").append(processors).append(" CPUs -> ").append(count).append(";");
            }
        }
        assert unexpectedCounts.length() == 0 : "expected 2 chunk workers for each case:" + unexpectedCounts;
        assert computeChunkWorkerCount(6, 6) == 2;
        assert computeChunkWorkerCount(12, 12) == 6;
        assert computeChunkWorkerCount(12, 3) == 3 : "never exceed vanilla count";
        assert computeChunkWorkerCount(32, 24) == 10 : "capped at 10";

        int orig = Thread.currentThread().getPriority();
        enterBootPriority();
        assert Thread.currentThread().getPriority() == BOOT_THREAD_PRIORITY : "should lower priority";
        enterBootPriority(); // idempotent: must not clobber savedClientPriority
        exitBootPriority();
        assert Thread.currentThread().getPriority() == orig : "should restore priority";

        final int[] workerPriority = new int[1];
        final boolean[] workerDaemon = new boolean[1];
        getBootPool().submit(new Runnable() {
            @Override
            public void run() {
                Thread t = Thread.currentThread();
                workerPriority[0] = t.getPriority();
                workerDaemon[0] = t.isDaemon();
            }
        }).get();
        assert workerPriority[0] == BOOT_THREAD_PRIORITY : "worker priority";
        assert workerDaemon[0] : "worker daemon";
        shutdownBootPool();

        System.out.println("BootScheduler self-check OK");
    }
}
