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
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.DeflaterOutputStream;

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
                    rf.close();
                } catch (IOException e) {
                    Config.LOG.warn("[LiteOptimizer] chunk_io_optimization failed closing evicted region: {}", e.toString());
                }
            }
            evicted++;
        }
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
     * When 2+ chunks are waiting in {@code chunksToSave}, compresses up to {@link #MAX_BATCH} in
     * parallel and writes them to their {@link RegionFile}s. Returns {@code true} if a batch was
     * processed, or {@code false} to let vanilla handle a 0- or 1-chunk queue directly.
     */
    public static boolean writeBatchIfQueued(
        File chunkSaveLocation,
        Map<ChunkPos, NBTTagCompound> chunksToSave,
        Set<ChunkPos> chunksBeingSaved
    ) {
        if (chunksToSave.size() < 2) {
            return false;
        }
        final List<ChunkPos> positions = new ArrayList<ChunkPos>(MAX_BATCH);
        final List<NBTTagCompound> tags = new ArrayList<NBTTagCompound>(MAX_BATCH);

        Iterator<ChunkPos> it = chunksToSave.keySet().iterator();
        while (it.hasNext() && positions.size() < MAX_BATCH) {
            ChunkPos pos = it.next();
            chunksBeingSaved.add(pos);
            NBTTagCompound nbt = chunksToSave.remove(pos);
            if (nbt != null) {
                positions.add(pos);
                tags.add(nbt);
            } else {
                chunksBeingSaved.remove(pos);
            }
        }
        if (positions.isEmpty()) {
            return false;
        }

        final int count = positions.size();
        final ExposedByteArrayOutputStream[] compressed = new ExposedByteArrayOutputStream[count];
        final Throwable[] errors = new Throwable[count];
        final CountDownLatch latch = new CountDownLatch(count);
        ThreadPoolExecutor pool = getIoPool();

        try {
            for (int i = 0; i < count; i++) {
                final int idx = i;
                final NBTTagCompound nbt = tags.get(i);
                pool.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            ExposedByteArrayOutputStream baos = new ExposedByteArrayOutputStream(8096);
                            DataOutputStream dos = new DataOutputStream(
                                new BufferedOutputStream(new DeflaterOutputStream(baos))
                            );
                            try {
                                CompressedStreamTools.write(nbt, dos);
                            } finally {
                                dos.close();
                            }
                            compressed[idx] = baos;
                        } catch (Throwable t) {
                            errors[idx] = t;
                        } finally {
                            latch.countDown();
                        }
                    }
                });
            }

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

            for (int i = 0; i < count; i++) {
                ChunkPos pos = positions.get(i);
                if (errors[i] != null) {
                    Config.LOG.error("Failed to save chunk", errors[i]);
                    continue;
                }
                ExposedByteArrayOutputStream baos = compressed[i];
                if (baos != null) {
                    try {
                        RegionFile region = RegionFileCache.createOrLoadRegionFile(chunkSaveLocation, pos.x, pos.z);
                        ((RegionFileInvoker) (Object) region).liteoptimizer$writeChunk(
                            pos.x & 31, pos.z & 31, baos.rawBuf(), baos.rawCount()
                        );
                    } catch (Throwable t) {
                        Config.LOG.error("Failed to save chunk", t);
                    }
                }
            }
        } finally {
            for (int i = 0; i < count; i++) {
                chunksBeingSaved.remove(positions.get(i));
            }
        }
        return true;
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
