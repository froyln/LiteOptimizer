package dev.froyln.liteoptimizer.world;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.function.Supplier;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.storage.RegionFile;
import net.minecraft.world.chunk.storage.RegionFileCache;

/**
 * Bounded ahead-of-time chunk region reader and zlib NBT decompressor sharing
 * {@link ChunkIoOptimizer#getSharedIoPool()}. Uses {@code RegionFileCache.getRegionFileIfExists}
 * so ungenerated regions never create empty {@code .mca} files on disk, and invalidates entries
 * immediately on {@code addChunkToPending} and {@code flush}.
 */
public final class ChunkReadPrefetcher {
    public static final int MAX_ENTRIES = 64;
    private static final Object MISSING = new Object();

    private static final LinkedHashMap<Key, CompletableFuture<Object>> CACHE =
        new LinkedHashMap<Key, CompletableFuture<Object>>(MAX_ENTRIES * 2, 0.75F, false);

    private ChunkReadPrefetcher() {
    }

    public static void prefetch(
            final File saveDir,
            final int cx,
            final int cz,
            Map<ChunkPos, NBTTagCompound> pendingSaves) {
        if (saveDir == null) {
            return;
        }
        if (pendingSaves != null && pendingSaves.containsKey(new ChunkPos(cx, cz))) {
            return;
        }
        final Key key = new Key(saveDir, ChunkPos.asLong(cx, cz));
        final CompletableFuture<Object> future;
        synchronized (CACHE) {
            if (CACHE.containsKey(key)) {
                return;
            }
            evictIfFull();
            future = new CompletableFuture<Object>();
            CACHE.put(key, future);
        }
        ThreadPoolExecutor pool = ChunkIoOptimizer.getSharedIoPool();
        try {
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    if (future.isCancelled()) {
                        return;
                    }
                    try {
                        DataInputStream stream;
                        synchronized (RegionFileCache.class) {
                            RegionFile rf = RegionFileCache.getRegionFileIfExists(saveDir, cx, cz);
                            stream = rf == null ? null : rf.getChunkDataInputStream(cx & 31, cz & 31);
                        }
                        if (stream == null) {
                            future.complete(MISSING);
                            return;
                        }
                        NBTTagCompound tag;
                        try (DataInputStream in = stream) {
                            tag = CompressedStreamTools.read(in);
                        }
                        future.complete(tag != null ? tag : MISSING);
                    } catch (Throwable t) {
                        future.complete(MISSING);
                    }
                }
            });
        } catch (Throwable submitFail) {
            synchronized (CACHE) {
                CACHE.remove(key, future);
            }
        }
    }

    /** Pure-Java unit-testable prefetch entrypoint without {@link RegionFileCache}. */
    public static void prefetchWithSupplierForTest(final File saveDir, final int cx, final int cz, final Supplier<Object> loader) {
        final Key key = new Key(saveDir, ChunkPos.asLong(cx, cz));
        final CompletableFuture<Object> future;
        synchronized (CACHE) {
            if (CACHE.containsKey(key)) {
                return;
            }
            evictIfFull();
            future = new CompletableFuture<Object>();
            CACHE.put(key, future);
        }
        ChunkIoOptimizer.getSharedIoPool().execute(new Runnable() {
            @Override
            public void run() {
                if (future.isCancelled()) {
                    return;
                }
                try {
                    Object res = loader.get();
                    future.complete(res != null ? res : MISSING);
                } catch (Throwable t) {
                    future.complete(MISSING);
                }
            }
        });
    }

    public static NBTTagCompound takePrefetched(File saveDir, int cx, int cz) throws IOException {
        Object res = takeRaw(saveDir, cx, cz);
        return (res instanceof NBTTagCompound) ? (NBTTagCompound) res : null;
    }

    public static Object takeRawForTest(File saveDir, int cx, int cz) {
        Object res = takeRaw(saveDir, cx, cz);
        return res == MISSING ? null : res;
    }

    private static Object takeRaw(File saveDir, int cx, int cz) {
        if (saveDir == null) {
            return null;
        }
        Key key = new Key(saveDir, ChunkPos.asLong(cx, cz));
        CompletableFuture<Object> future;
        synchronized (CACHE) {
            future = CACHE.remove(key);
        }
        if (future == null) {
            return null;
        }
        try {
            return future.get();
        } catch (Exception e) {
            return null;
        }
    }

    public static void invalidate(File saveDir, int cx, int cz) {
        if (saveDir == null) {
            return;
        }
        Key key = new Key(saveDir, ChunkPos.asLong(cx, cz));
        CompletableFuture<Object> removed;
        synchronized (CACHE) {
            removed = CACHE.remove(key);
        }
        if (removed != null) {
            removed.cancel(false);
        }
    }

    public static void invalidateDir(File saveDir) {
        if (saveDir == null) {
            return;
        }
        synchronized (CACHE) {
            Iterator<Map.Entry<Key, CompletableFuture<Object>>> it = CACHE.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<Key, CompletableFuture<Object>> entry = it.next();
                if (saveDir.equals(entry.getKey().dir)) {
                    entry.getValue().cancel(false);
                    it.remove();
                }
            }
        }
    }

    public static int getCacheSizeForTest() {
        synchronized (CACHE) {
            return CACHE.size();
        }
    }

    public static void clearAllForTest() {
        synchronized (CACHE) {
            for (CompletableFuture<Object> f : CACHE.values()) {
                f.cancel(false);
            }
            CACHE.clear();
        }
    }

    private static void evictIfFull() {
        while (CACHE.size() >= MAX_ENTRIES) {
            Iterator<Map.Entry<Key, CompletableFuture<Object>>> it = CACHE.entrySet().iterator();
            if (!it.hasNext()) {
                break;
            }
            Map.Entry<Key, CompletableFuture<Object>> oldest = it.next();
            oldest.getValue().cancel(false);
            it.remove();
        }
    }

    private static final class Key {
        final File dir;
        final long posLong;

        Key(File dir, long posLong) {
            this.dir = dir;
            this.posLong = posLong;
        }

        @Override
        public int hashCode() {
            return 31 * dir.hashCode() + (int) (posLong ^ (posLong >>> 32));
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Key)) {
                return false;
            }
            Key k = (Key) o;
            return posLong == k.posLong && dir.equals(k.dir);
        }
    }
}
