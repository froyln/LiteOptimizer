package me.jellysquid.mods.sodium.client.render.chunk.compile;

import it.unimi.dsi.fastutil.objects.Reference2ReferenceLinkedOpenHashMap;
import me.jellysquid.mods.sodium.client.SodiumClientMod;
import me.jellysquid.mods.sodium.client.gl.device.RenderDevice;
import me.jellysquid.mods.sodium.client.model.vertex.type.ChunkVertexType;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkGraphicsState;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkRenderBackend;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkRenderContainer;
import me.jellysquid.mods.sodium.client.render.chunk.passes.BlockRenderPassManager;
import me.jellysquid.mods.sodium.client.render.chunk.tasks.ChunkRenderBuildTask;
import me.jellysquid.mods.sodium.client.render.chunk.tasks.ChunkRenderEmptyBuildTask;
import me.jellysquid.mods.sodium.client.render.chunk.tasks.ChunkRenderRebuildTask;
import me.jellysquid.mods.sodium.client.render.chunk.tasks.ChunkRenderTranslucencySortTask;
import me.jellysquid.mods.sodium.client.render.pipeline.context.ChunkRenderCacheLocal;
import me.jellysquid.mods.sodium.client.util.task.CancellationSource;
import me.jellysquid.mods.sodium.client.world.WorldSlice;
import me.jellysquid.mods.sodium.client.world.cloned.ChunkRenderContext;
import me.jellysquid.mods.sodium.client.world.cloned.ClonedChunkSectionCache;
import me.jellysquid.mods.sodium.common.util.collections.DequeDrain;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.util.ReportedException;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public class ChunkBuilder<T extends ChunkGraphicsState> {
    /**
     * The maximum number of jobs that can be queued for a given worker thread.
     */
    private static final int TASK_QUEUE_LIMIT_PER_WORKER = 2;
    private static final long DEFAULT_DEFERRED_UPLOAD_BUDGET_NS = 2_000_000L;
    private static final int DEFERRED_UPLOAD_BATCH_LIMIT = 8;
    /**
     * Finished meshes hold direct memory until the render thread uploads them, and the upload rate does not grow
     * with the worker count. Stop scheduling here, or a CPU with many cores can fill direct memory.
     */
    private static final int MAX_PENDING_UPLOADS = 128;

    private static final Logger LOGGER = LogManager.getLogger("ChunkBuilder");

    private final Deque<WrappedTask<T>> buildQueue = new ConcurrentLinkedDeque<>();
    private final Deque<ChunkBuildResult<T>> uploadQueue = new ConcurrentLinkedDeque<>();
    private final Deque<Throwable> failureQueue = new ConcurrentLinkedDeque<>();

    // Guard handoffs between queued, building, waiting for a blocking join, and uploading.
    private final Object jobNotifier = new Object();
    private final Deque<CompletableFuture<ChunkBuildResult<T>>> blockingFutures = new ArrayDeque<>();
    private final Deque<ChunkBuildResult<T>> priorityUploads = new ArrayDeque<>();
    private final Deque<ChunkBuildResult<T>> readyUploads = new ConcurrentLinkedDeque<>();
    private long deferredUploadBudgetNs = DEFAULT_DEFERRED_UPLOAD_BUDGET_NS;
    private boolean priorityOnlyNextUpload;
    private int activeBuilds;
    private boolean uploading;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final List<Thread> threads = new ArrayList<>();

    private ClonedChunkSectionCache sectionCache;
    private ChunkRenderCacheLocal immediateCache;
    private ChunkBuildBuffers immediateBuffers;

    private World world;
    private Vec3d cameraPosition = Vec3d.ZERO;
    private BlockRenderPassManager renderPassManager;

    private final int limitThreads;
    private final ChunkVertexType vertexType;
    private final ChunkRenderBackend<T> backend;
    private final long layoutEpoch;

    public ChunkBuilder(ChunkVertexType vertexType, ChunkRenderBackend<T> backend) {
        this.vertexType = vertexType;
        this.backend = backend;
        this.limitThreads = getThreadCount();
        this.layoutEpoch = vertexType instanceof me.jellysquid.mods.sodium.client.render.chunk.format.sfp.SFPModelVertexType
                ? ((me.jellysquid.mods.sodium.client.render.chunk.format.sfp.SFPModelVertexType) vertexType).getLayoutEpoch()
                : 0L;
    }

    /**
     * Returns the remaining number of build tasks which should be scheduled this frame. If an attempt is made to
     * spawn more tasks than the budget allows, it will block until resources become available.
     */
    public int getSchedulingBudget() {
        int uploadRoom = MAX_PENDING_UPLOADS - this.uploadQueue.size() - this.readyUploads.size();
        return Math.max(0, Math.min(uploadRoom, this.limitThreads * TASK_QUEUE_LIMIT_PER_WORKER) - this.buildQueue.size());
    }

    /**
     * Spawns a number of work-stealing threads to process results in the build queue. If the builder is already
     * running, this method does nothing and exits.
     */
    public void startWorkers() {
        if (this.running.getAndSet(true)) {
            return;
        }

        if (!this.threads.isEmpty()) {
            throw new IllegalStateException("Threads are still alive while in the STOPPED state");
        }

        try {
            Minecraft client = Minecraft.getMinecraft();

            for (int i = 0; i < this.limitThreads; i++) {
                ChunkBuildBuffers buffers = new ChunkBuildBuffers(this.vertexType, this.renderPassManager, this.backend.workerStaging());
                ChunkRenderCacheLocal pipeline = new ChunkRenderCacheLocal(client, this.world);

                WorkerRunnable worker = new WorkerRunnable(buffers, pipeline);

                Thread thread = new Thread(worker, "Chunk Render Task Executor #" + i);
                thread.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 2));
                this.threads.add(thread);
                thread.start();
            }

            LOGGER.info("Started {} worker threads", this.threads.size());
        } catch (RuntimeException | Error failure) {
            // No manager owns the builder yet. Join any workers already holding this world.
            this.stopWorkers();
            throw failure;
        }
    }

    /**
     * Notifies all worker threads to stop and blocks until all workers terminate. After the workers have been shut
     * down, all tasks are cancelled and the pending queues are cleared. If the builder is already stopped, this
     * method does nothing and exits.
     */
    public void stopWorkers() {
        if (!this.running.getAndSet(false)) {
            return;
        }

        LOGGER.info("Stopping worker threads");

        // Notify all worker threads to wake up, where they will then terminate
        synchronized (this.jobNotifier) {
            this.jobNotifier.notifyAll();
        }

        // Wait for every remaining thread to terminate
        boolean interrupted = false;
        for (Thread thread : this.threads) {
            while (thread.isAlive()) {
                try {
                    thread.join();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        }

        this.threads.clear();

        // Drop any pending work queues and cancel futures
        synchronized (this.jobNotifier) {
            this.uploadQueue.clear();
            this.priorityUploads.clear();
            this.readyUploads.clear();
            this.priorityOnlyNextUpload = false;
            this.failureQueue.clear();

            for (WrappedTask<?> job : this.buildQueue) {
                job.future.cancel(true);
                job.task.releaseResources();
            }

            this.buildQueue.clear();
            this.blockingFutures.clear();
        }

        this.world = null;
        this.sectionCache = null;
        this.immediateCache = null;
        this.immediateBuffers = null;
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    public void cleanupSectionCache() {
        this.sectionCache.cleanup();
    }

    /**
     * Prevent sort updates from taking priority over rebuild updates in the upload queue.
     */
    public Iterator<ChunkBuildResult<T>> filterChunkBuilds(Iterator<ChunkBuildResult<T>> uploadIterator) {
        Reference2ReferenceLinkedOpenHashMap<ChunkRenderContainer<T>, ChunkBuildResult<T>> map = new Reference2ReferenceLinkedOpenHashMap<>();

        while (uploadIterator.hasNext()) {
            ChunkBuildResult<T> result = uploadIterator.next();
            ChunkRenderContainer<T> section = result.render;
            if (result.revision != section.getBuildRevision() || result.layoutEpoch != this.layoutEpoch) {
                continue;
            }

            ChunkBuildResult<T> oldResult = map.get(section);

            // Allow a result to replace the previous result in the map if one of the following conditions hold:
            // * There is no previous upload in the queue
            // * The new upload replaces more render types than the old one (in practice, is a rebuild while the other is a sort)
            if(oldResult == null || result.passesToUpload.length >= oldResult.passesToUpload.length) {
                map.put(section, result);
            }
        }

        return map.values().iterator();
    }

    void setDeferredUploadBudgetNs(long budgetNs) {
        this.deferredUploadBudgetNs = budgetNs;
    }

    /**
     * Processes pending build task uploads using the chunk render backend. Priority uploads
     * (blocking/immediate rebuilds) always drain immediately; deferred uploads share a per-frame
     * time budget while guaranteeing forward progress of at least one upload when idle.
     */
    public boolean performPendingUploads() {
        boolean priorityOnly;
        List<ChunkBuildResult<T>> priorityBatch = null;
        synchronized (this.jobNotifier) {
            priorityOnly = this.priorityOnlyNextUpload;
            this.priorityOnlyNextUpload = false;
            boolean hasPriority = !this.priorityUploads.isEmpty();
            boolean hasDeferred = !priorityOnly && (!this.uploadQueue.isEmpty() || !this.readyUploads.isEmpty());
            if (!hasPriority && !hasDeferred) {
                return false;
            }
            this.uploading = true;
            if (hasPriority) {
                priorityBatch = new ArrayList<>(this.priorityUploads.size());
                while (!this.priorityUploads.isEmpty()) {
                    priorityBatch.add(this.priorityUploads.remove());
                }
            }
        }

        try {
            boolean uploadedAny = false;
            long deferredStartNs = System.nanoTime();

            if (priorityBatch != null) {
                Iterator<ChunkBuildResult<T>> filteredPriority = this.filterChunkBuilds(priorityBatch.iterator());
                if (filteredPriority.hasNext()) {
                    this.backend.upload(RenderDevice.INSTANCE.createCommandList(), filteredPriority);
                    uploadedAny = true;
                }
            }

            if (!priorityOnly && (!this.uploadQueue.isEmpty() || !this.readyUploads.isEmpty())) {
                if (!this.uploadQueue.isEmpty()) {
                    Iterator<ChunkBuildResult<T>> merged = this.readyUploads.isEmpty()
                            ? new DequeDrain<>(this.uploadQueue)
                            : new ConcatIterator<>(new DequeDrain<>(this.readyUploads), new DequeDrain<>(this.uploadQueue));
                    Iterator<ChunkBuildResult<T>> filtered = this.filterChunkBuilds(merged);
                    while (filtered.hasNext()) {
                        this.readyUploads.add(filtered.next());
                    }
                }

                int maxBatch = this.deferredUploadBudgetNs <= 0L ? 1 : DEFERRED_UPLOAD_BATCH_LIMIT;
                while (!this.readyUploads.isEmpty()) {
                    if (uploadedAny && (System.nanoTime() - deferredStartNs) >= this.deferredUploadBudgetNs) {
                        break;
                    }
                    Iterator<ChunkBuildResult<T>> budgeted = new BudgetedUploadIterator(
                            this.readyUploads, this.layoutEpoch, deferredStartNs, this.deferredUploadBudgetNs, uploadedAny, maxBatch);
                    if (!budgeted.hasNext()) {
                        break;
                    }
                    this.backend.upload(RenderDevice.INSTANCE.createCommandList(), budgeted);
                    uploadedAny = true;
                }
            }

            return uploadedAny;
        } finally {
            synchronized (this.jobNotifier) {
                this.uploading = false;
            }
        }
    }

    public boolean enqueueFutureUploads() {
        boolean joined = false;
        while (true) {
            CompletableFuture<ChunkBuildResult<T>> future;
            synchronized (this.jobNotifier) {
                future = this.blockingFutures.peek();
            }
            if (future == null) {
                return joined;
            }

            // Join outside the lock: workers must be free to take queued jobs.
            ChunkBuildResult<T> result = null;
            try {
                result = future.join();
            } catch (CancellationException ignored) {
                // Cancelled rebuilds have no result to upload.
            } finally {
                synchronized (this.jobNotifier) {
                    if (result != null) {
                        this.priorityUploads.add(result);
                    }
                    this.priorityOnlyNextUpload = true;
                    this.blockingFutures.remove();
                }
            }
            joined = true;
        }
    }

    public void handleFailures() {
        Iterator<Throwable> errorIterator = new DequeDrain<>(this.failureQueue);

        if (errorIterator.hasNext()) {
            // If there is any exception from the build failure queue, throw it
            Throwable ex = errorIterator.next();

            if (ex instanceof ReportedException) {
                // Propagate CrashExceptions directly to provide extra information
                throw (ReportedException) ex;
            } else {
                throw new RuntimeException("Chunk build failed", ex);
            }
        }
    }

    public CompletableFuture<ChunkBuildResult<T>> schedule(ChunkRenderBuildTask<T> task) {
        return this.schedule(task, future -> {});
    }

    private CompletableFuture<ChunkBuildResult<T>> schedule(ChunkRenderBuildTask<T> task,
                                                              Consumer<CompletableFuture<ChunkBuildResult<T>>> register) {
        synchronized (this.jobNotifier) {
            if (!this.running.get()) {
                throw new IllegalStateException("Executor is stopped");
            }

            WrappedTask<T> job = new WrappedTask<>(task);
            register.accept(job.future);
            this.buildQueue.add(job);
            this.jobNotifier.notify();
            return job.future;
        }
    }

    /**
     * Sets the current camera position of the player used for task prioritization.
     */
    public void setCameraPosition(double x, double y, double z) {
        this.cameraPosition = new Vec3d(x, y, z);
    }

    /**
     * Returns the current camera position of the player used for task prioritization.
     */
    public Vec3d getCameraPosition() {
        return this.cameraPosition;
    }

    public boolean hasPendingWork() {
        synchronized (this.jobNotifier) {
            return !this.buildQueue.isEmpty() || this.activeBuilds != 0 || !this.blockingFutures.isEmpty()
                    || !this.uploadQueue.isEmpty() || !this.priorityUploads.isEmpty() || !this.readyUploads.isEmpty()
                    || this.uploading;
        }
    }

    private void finishBuild() {
        synchronized (this.jobNotifier) {
            this.activeBuilds--;
        }
    }

    /**
     * Initializes this chunk builder for the given world. If the builder is already running (which can happen during
     * a world teleportation event), the worker threads will first be stopped and all pending tasks will be discarded
     * before being started again.
     * @param world The world instance
     * @param renderPassManager The render pass manager used for the world
     */
    public void init(WorldClient world, BlockRenderPassManager renderPassManager) {
        if (world == null) {
            throw new NullPointerException("World is null");
        }

        this.stopWorkers();

        this.world = world;
        this.renderPassManager = renderPassManager;
        this.sectionCache = new ClonedChunkSectionCache(this.world);

        this.startWorkers();
    }

    /**
     * Returns the "optimal" number of threads to be used for chunk build tasks. This is always at least one thread,
     * but can be up to the number of available processor threads on the system.
     */
    private static int getOptimalThreadCount() {
        return MathHelper.clamp(Math.max(getMaxThreadCount() / 3, getMaxThreadCount() - 6), 1, 10);
    }

    private static int getThreadCount() {
        int requested = SodiumClientMod.options().performance.chunkBuilderThreads;
        return requested <= 0 ? getOptimalThreadCount() : Math.min(requested, getMaxThreadCount());
    }

    private static int getMaxThreadCount() {
        return Runtime.getRuntime().availableProcessors();
    }

    private void handleCompletion(CompletableFuture<ChunkBuildResult<T>> future) {
        future.whenComplete((res, ex) -> {
            if (future.isCancelled()) {
                return;
            }
            if (ex != null) {
                this.failureQueue.add(ex);
            } else if (res != null) {
                this.enqueueUpload(res);
            }
        });
    }

    /**
     * Creates a rebuild task and defers it to the work queue. When the task is completed, it will be moved onto the
     * completed uploads queued which will then be drained during the next available synchronization point with the
     * main thread.
     * @param render The render to rebuild
     */
    public void deferRebuild(ChunkRenderContainer<T> render) {
        this.schedule(this.createRebuildTask(render), this::handleCompletion);
    }

    /**
     * Creates a rebuild task and defers it to the work queue. When the task is completed, it will be moved onto the
     * completed uploads queued which will then be drained during the next available synchronization point with the
     * main thread.
     * @param render The render to rebuild
     */
    public void deferSort(ChunkRenderContainer<T> render) {
        this.scheduleSortTaskAsync(render);
    }


    /**
     * Enqueues the build task result to the pending result queue to be later processed during the next available
     * synchronization point on the main thread.
     * @param result The build task's result
     */
    private void enqueueUpload(ChunkBuildResult<T> result) {
        this.uploadQueue.add(result);
    }

    /**
     * Schedules a rebuild whose result is joined and uploaded at the blocking synchronization point.
     * @param render The render to rebuild
     */
    public CompletableFuture<ChunkBuildResult<T>> scheduleRebuildTaskAsync(ChunkRenderContainer<T> render) {
        return this.schedule(this.createRebuildTask(render), this.blockingFutures::add);
    }

    /** Runs a section rebuild on the render thread for Tweakeroo's immediate-build setting. */
    public void scheduleRebuildTaskImmediate(ChunkRenderContainer<T> render) {
        if (this.immediateCache == null) {
            this.immediateCache = new ChunkRenderCacheLocal(Minecraft.getMinecraft(), this.world);
            this.immediateBuffers = new ChunkBuildBuffers(this.vertexType, this.renderPassManager, this.backend.workerStaging());
        }
        ChunkRenderBuildTask<T> task = this.createRebuildTask(render);
        synchronized (this.jobNotifier) {
            this.activeBuilds++;
        }
        try {
            try {
                ChunkBuildResult<T> result = task.performBuild(this.immediateCache, this.immediateBuffers, () -> false);
                if (result != null) {
                    synchronized (this.jobNotifier) {
                        this.priorityUploads.add(result);
                    }
                }
            } catch (Throwable ex) {
                this.failureQueue.add(ex);
            } finally {
                this.immediateBuffers.releaseRenderData();
                task.releaseResources();
            }
        } finally {
            this.finishBuild();
        }
    }

    /**
     * Schedules a sort and sends its result to the deferred upload queue.
     * @param render The render to rebuild
     */
    public CompletableFuture<ChunkBuildResult<T>> scheduleSortTaskAsync(ChunkRenderContainer<T> render) {
        // A stale sort queue entry must not cancel a rebuild or copy pre-edit block entities.
        if (render.needsRebuild() || render.hasPendingBuild()) {
            return CompletableFuture.completedFuture(null);
        }
        return this.schedule(this.createSortTask(render), this::handleCompletion);
    }

    /**
     * Creates a task to rebuild the geometry of a {@link ChunkRenderContainer}.
     * @param render The render to rebuild
     */
    private ChunkRenderBuildTask<T> createRebuildTask(ChunkRenderContainer<T> render) {
        long revision = render.cancelRebuildTask();

        ChunkRenderContext context = WorldSlice.prepare(this.world, render.getChunkPos(), this.sectionCache);

        if (context == null) {
            return new ChunkRenderEmptyBuildTask<>(render, revision);
        } else {
            return new ChunkRenderRebuildTask<>(render, revision, context, render.getRenderOrigin()).withCameraPosition(this.cameraPosition);
        }
    }

    private ChunkRenderBuildTask<T> createSortTask(ChunkRenderContainer<T> render) {
        long revision = render.cancelRebuildTask();

        return new ChunkRenderTranslucencySortTask<>(render, revision, render.getRenderOrigin(), this.cameraPosition);
    }

    public void onChunkDataChanged(int x, int y, int z) {
        ClonedChunkSectionCache cache = this.sectionCache;
        if (cache != null) {
            cache.invalidate(x, y, z);
        }
    }

    public void onChunkColumnChanged(int x, int z) {
        ClonedChunkSectionCache cache = this.sectionCache;
        if (cache != null) {
            cache.invalidateColumn(x, z);
        }
    }

    private class WorkerRunnable implements Runnable {
        private final AtomicBoolean running = ChunkBuilder.this.running;

        // The re-useable build buffers used by this worker for building chunk meshes
        private final ChunkBuildBuffers bufferCache;

        // Making this thread-local provides a small boost to performance by avoiding the overhead in synchronizing
        // caches between different CPU cores
        private final ChunkRenderCacheLocal cache;

        public WorkerRunnable(ChunkBuildBuffers bufferCache, ChunkRenderCacheLocal cache) {
            this.bufferCache = bufferCache;
            this.cache = cache;
        }

        @Override
        public void run() {
            // Run until the chunk builder shuts down
            while (this.running.get()) {
                WrappedTask<T> job = this.getNextJob();

                if (job == null) {
                    continue;
                }

                try {
                    if (!job.isCancelled()) {
                        this.runJob(job);
                    } else {
                        job.task.releaseResources();
                    }
                } finally {
                    ChunkBuilder.this.finishBuild();
                }
            }
        }

        private void runJob(WrappedTask<T> job) {
            ChunkBuildResult<T> result;
            try {
                try {
                    result = job.task.performBuild(this.cache, this.bufferCache, job);
                } finally {
                    this.bufferCache.releaseRenderData();
                    job.task.releaseResources();
                }
            } catch (Throwable e) {
                job.future.completeExceptionally(e);
                SodiumClientMod.logger().error("Chunk build failed", e);
                return;
            }

            if (result != null) {
                job.future.complete(result);
            } else if (!job.isCancelled()) {
                job.future.completeExceptionally(new RuntimeException("No result was produced by the task"));
            }
        }

        /**
         * Returns the next task which this worker can work on or blocks until one becomes available. If no tasks are
         * currently available, it will wait on {@link ChunkBuilder#jobNotifier} field until notified.
         */
        private WrappedTask<T> getNextJob() {
            synchronized (ChunkBuilder.this.jobNotifier) {
                while (this.running.get()) {
                    WrappedTask<T> job = ChunkBuilder.this.buildQueue.poll();
                    if (job != null) {
                        ChunkBuilder.this.activeBuilds++;
                        return job;
                    }
                    try {
                        ChunkBuilder.this.jobNotifier.wait();
                    } catch (InterruptedException ignored) {
                    }
                }
            }

            return null;
        }
    }

    private static class WrappedTask<T extends ChunkGraphicsState> implements CancellationSource {
        private final ChunkRenderBuildTask<T> task;
        private final CompletableFuture<ChunkBuildResult<T>> future;

        private WrappedTask(ChunkRenderBuildTask<T> task) {
            this.task = task;
            this.future = new CompletableFuture<>();
        }

        @Override
        public boolean isCancelled() {
            return this.future.isCancelled();
        }
    }

    private static final class ConcatIterator<E> implements Iterator<E> {
        private final Iterator<E> first;
        private final Iterator<E> second;

        private ConcatIterator(Iterator<E> first, Iterator<E> second) {
            this.first = first;
            this.second = second;
        }

        @Override
        public boolean hasNext() {
            return this.first.hasNext() || this.second.hasNext();
        }

        @Override
        public E next() {
            return this.first.hasNext() ? this.first.next() : this.second.next();
        }
    }

    private final class BudgetedUploadIterator implements Iterator<ChunkBuildResult<T>> {
        private final Deque<ChunkBuildResult<T>> queue;
        private final long layoutEpoch;
        private final long startNs;
        private final long budgetNs;
        private final int maxItems;
        private int yielded;
        private boolean uploadedAny;
        private ChunkBuildResult<T> nextItem;

        private BudgetedUploadIterator(Deque<ChunkBuildResult<T>> queue, long layoutEpoch,
                                       long startNs, long budgetNs, boolean alreadyUploadedAny) {
            this(queue, layoutEpoch, startNs, budgetNs, alreadyUploadedAny, Integer.MAX_VALUE);
        }

        private BudgetedUploadIterator(Deque<ChunkBuildResult<T>> queue, long layoutEpoch,
                                       long startNs, long budgetNs, boolean alreadyUploadedAny, int maxItems) {
            this.queue = queue;
            this.layoutEpoch = layoutEpoch;
            this.startNs = startNs;
            this.budgetNs = budgetNs;
            this.uploadedAny = alreadyUploadedAny;
            this.maxItems = maxItems;
        }

        @Override
        public boolean hasNext() {
            if (this.nextItem != null) {
                return true;
            }
            if (this.yielded >= this.maxItems) {
                return false;
            }
            if (this.uploadedAny && (System.nanoTime() - this.startNs) >= this.budgetNs) {
                return false;
            }
            ChunkBuildResult<T> candidate;
            while ((candidate = this.queue.poll()) != null) {
                if (candidate.revision != candidate.render.getBuildRevision()
                        || candidate.layoutEpoch != this.layoutEpoch) {
                    continue;
                }
                this.nextItem = candidate;
                return true;
            }
            return false;
        }

        @Override
        public ChunkBuildResult<T> next() {
            if (!this.hasNext()) {
                throw new NoSuchElementException();
            }
            ChunkBuildResult<T> item = this.nextItem;
            this.nextItem = null;
            this.yielded++;
            this.uploadedAny = true;
            return item;
        }
    }
}
