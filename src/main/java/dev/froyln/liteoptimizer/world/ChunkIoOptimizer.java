package dev.froyln.liteoptimizer.world;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.DeflaterOutputStream;

import org.apache.logging.log4j.Logger;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.storage.RegionFile;
import net.minecraft.world.chunk.storage.RegionFileCache;

import dev.froyln.liteoptimizer.boot.BootScheduler;
import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.mixin.world.chunk_io_optimization.RegionFileInvoker;

/**
 * C2ME-style chunk I/O helpers:
 * <ul>
 *   <li>Access-order LRU eviction for {@link RegionFileCache} (evicts oldest 32 files instead of
 *       closing all 256 open region files at once).</li>
 *   <li>Parallel zlib NBT compression of queued chunks in {@code AnvilChunkLoader.writeNextIO} on a
 *       bounded low-priority worker pool, writing bit-identical {@code .mca} payloads via
 *       {@link RegionFile}.</li>
 * </ul>
 */
public final class ChunkIoOptimizer {
    private static final int MAX_BATCH = 8;
    private static final int LRU_EVICT_COUNT = 32;
    private static final AtomicInteger IO_WORKER_ID = new AtomicInteger(1);

    private static ThreadPoolExecutor ioPool;

    private ChunkIoOptimizer() {
    }

    /** Creates an access-order LRU map for {@code RegionFileCache.REGIONS_BY_FILE}. */
    public static Map<File, RegionFile> createLruMap() {
        return new LinkedHashMap<File, RegionFile>(256, 0.75f, true);
    }

    /** Closes a region file while holding its monitor so concurrent reads/writes cannot race close(). */
    public static void closeRegionFile(RegionFile regionFile) throws IOException {
        if (regionFile != null) {
            synchronized (regionFile) {
                regionFile.close();
            }
        }
    }

    /** Evicts only the least-recently-used region files instead of closing all 256. */
    public static void evictLeastRecentlyUsed(Map<File, RegionFile> cache) {
        int evicted = 0;
        Iterator<Map.Entry<File, RegionFile>> it = cache.entrySet().iterator();
        while (it.hasNext() && evicted < LRU_EVICT_COUNT) {
            Map.Entry<File, RegionFile> entry = it.next();
            RegionFile rf = entry.getValue();
            it.remove();
            if (rf != null) {
                try {
                    closeRegionFile(rf);
                } catch (IOException e) {
                    Config.LOG.warn("[LiteOptimizer] chunk_io_optimization failed closing evicted region: {}", e.toString());
                }
            }
            evicted++;
        }
    }

    public static synchronized ThreadPoolExecutor getSharedIoPool() {
        return getIoPool();
    }

    private static synchronized ThreadPoolExecutor getIoPool() {
        if (ioPool == null || ioPool.isShutdown()) {
            int threads = BootScheduler.computeBootWorkerCount(Runtime.getRuntime().availableProcessors());
            ThreadPoolExecutor pool = new ThreadPoolExecutor(
                threads,
                threads,
                30L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<Runnable>(),
                new ThreadFactory() {
                    @Override
                    public Thread newThread(Runnable r) {
                        Thread t = new Thread(r, "LiteOptimizer Chunk IO #" + IO_WORKER_ID.getAndIncrement());
                        t.setDaemon(true);
                        t.setPriority(Thread.MIN_PRIORITY);
                        return t;
                    }
                }
            );
            pool.allowCoreThreadTimeOut(true);
            ioPool = pool;
        }
        return ioPool;
    }

    /**
     * Drains one chunk or a bounded batch. The caller must hold the same per-loader lock for
     * every call, including the empty-queue check made by {@code flush()}.
     */
    public static boolean writeNextQueued(
        File chunkSaveLocation,
        Map<ChunkPos, NBTTagCompound> chunksToSave,
        Logger vanillaLogger
    ) {
        if (chunksToSave.size() >= 2) {
            return writeBatchIfQueued(chunkSaveLocation, chunksToSave);
        }
        Iterator<Map.Entry<ChunkPos, NBTTagCompound>> it = chunksToSave.entrySet().iterator();
        if (!it.hasNext()) {
            return false;
        }
        Map.Entry<ChunkPos, NBTTagCompound> entry = it.next();
        ChunkPos pos = entry.getKey();
        NBTTagCompound nbt = entry.getValue();
        try {
            // As in vanilla, close commits the payload, so do not close after a serialization failure.
            // Here only the in-memory compressor closes. The region commit requires successful compression.
            commit(chunkSaveLocation, pos, compress(nbt));
        } catch (Exception e) {
            vanillaLogger.error("Failed to save chunk", e);
        } finally {
            finish(chunksToSave, pos, nbt);
        }
        return true;
    }

    private static ExposedByteArrayOutputStream compress(NBTTagCompound nbt) throws IOException {
        ExposedByteArrayOutputStream bytes = new ExposedByteArrayOutputStream(8096);
        try (DataOutputStream output = new DataOutputStream(
                new BufferedOutputStream(new DeflaterOutputStream(bytes)))) {
            CompressedStreamTools.write(nbt, output);
        }
        return bytes;
    }

    private static void commit(File directory, ChunkPos pos, ExposedByteArrayOutputStream bytes) {
        // RegionFileCache uses this monitor for both LRU eviction and clearing the cache.
        synchronized (RegionFileCache.class) {
            RegionFile region = RegionFileCache.createOrLoadRegionFile(directory, pos.x, pos.z);
            ((RegionFileInvoker) (Object) region).liteoptimizer$writeChunk(
                pos.x & 31, pos.z & 31, bytes.rawBuf(), bytes.rawCount()
            );
        }
    }

    private static void finish(Map<ChunkPos, NBTTagCompound> pending, ChunkPos pos, NBTTagCompound written) {
        // Vanilla uses ConcurrentHashMap. Keep the snapshot visible to loadChunk and leave
        // chunksBeingSaved empty so addChunkToPending can replace it even during compression.
        // Compare by identity because distinct saves can have equal NBT.
        pending.computeIfPresent(pos, (key, current) -> current == written ? null : current);
    }

    private static boolean writeBatchIfQueued(
        File chunkSaveLocation,
        Map<ChunkPos, NBTTagCompound> chunksToSave
    ) {
        ThreadPoolExecutor pool = getIoPool();
        final List<ChunkPos> positions = new ArrayList<ChunkPos>(MAX_BATCH);
        final List<NBTTagCompound> tags = new ArrayList<NBTTagCompound>(MAX_BATCH);
        for (Map.Entry<ChunkPos, NBTTagCompound> entry : chunksToSave.entrySet()) {
            positions.add(entry.getKey());
            tags.add(entry.getValue());
            if (positions.size() == MAX_BATCH) break;
        }
        final int count = positions.size();
        if (count == 0) {
            return false;
        }

        final ExposedByteArrayOutputStream[] compressed = new ExposedByteArrayOutputStream[count];
        final Throwable[] errors = new Throwable[count];
        final CountDownLatch latch = new CountDownLatch(count);
        int submitted = 0;
        int uncounted = count;
        try {
            for (int i = 0; i < count; i++) {
                final int idx = i;
                final NBTTagCompound nbt = tags.get(i);
                pool.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            compressed[idx] = compress(nbt);
                        } catch (Throwable t) {
                            errors[idx] = t;
                        } finally {
                            latch.countDown();
                        }
                    }
                });
                submitted = i + 1;
                uncounted--;
            }
        } catch (Throwable submitFailure) {
            Config.LOG.warn(
                "[LiteOptimizer] chunk_io_optimization worker submission failed; compressing remainder synchronously: {}",
                submitFailure.toString()
            );
            for (int i = submitted; i < count; i++) {
                try {
                    compressed[i] = compress(tags.get(i));
                } catch (Throwable t) {
                    errors[i] = t;
                } finally {
                    uncounted--;
                    latch.countDown();
                }
            }
        } finally {
            while (uncounted > 0) {
                uncounted--;
                latch.countDown();
            }
            awaitUninterruptibly(latch);
        }

        for (int i = 0; i < count; i++) {
            ChunkPos pos = positions.get(i);
            try {
                if (errors[i] != null) {
                    Config.LOG.error("Failed to save chunk", errors[i]);
                    continue;
                }
                commit(chunkSaveLocation, pos, compressed[i]);
            } catch (Throwable t) {
                Config.LOG.error("Failed to save chunk", t);
            } finally {
                // Producers do not take the writer lock. Let them queue this position again now.
                finish(chunksToSave, pos, tags.get(i));
            }
        }
        return true;
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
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

    private static final class ExposedByteArrayOutputStream extends ByteArrayOutputStream {
        ExposedByteArrayOutputStream(int size) {
            super(size);
        }

        byte[] rawBuf() {
            return this.buf;
        }

        int rawCount() {
            return this.count;
        }
    }
}
