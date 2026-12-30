package me.jellysquid.mods.sodium.client.world.cloned;

import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.config.Option;
import it.unimi.dsi.fastutil.longs.Long2ReferenceLinkedOpenHashMap;
import me.jellysquid.mods.sodium.client.util.math.ChunkSectionPos;
import net.minecraft.world.World;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

public class ClonedChunkSectionCache {
    private static final int MAX_CACHE_SIZE = 512; /* number of entries */
    private static final int MAX_POOL_SIZE = 256; /* recycled sections with backing arrays */
    private static final long MAX_CACHE_DURATION = TimeUnit.SECONDS.toNanos(5); /* number of nanoseconds */

    private final World world;

    private final Long2ReferenceLinkedOpenHashMap<ClonedChunkSection> byPosition = new Long2ReferenceLinkedOpenHashMap<>();
    private final ArrayDeque<ClonedChunkSection> pool = new ArrayDeque<>();
    // Workers hand sections back here instead of contending with the render thread for this cache's lock
    private final ConcurrentLinkedQueue<ClonedChunkSection> released = new ConcurrentLinkedQueue<>();
    private long time; // updated once per frame to be the elapsed time since application start

    public ClonedChunkSectionCache(World world) {
        this.world = world;
        this.time = getMonotonicTimeSource();
    }

    public synchronized void cleanup() {
        this.drainReleased();
        this.time = getMonotonicTimeSource();
        Iterator<ClonedChunkSection> it = this.byPosition.values().iterator();
        while (it.hasNext()) {
            ClonedChunkSection entry = it.next();
            if (this.time > (entry.getLastUsedTimestamp() + MAX_CACHE_DURATION)) {
                it.remove();
                this.evictEntry(entry);
            }
        }
    }

    public synchronized ClonedChunkSection acquire(int x, int y, int z) {
        long key = ChunkSectionPos.asLong(x, y, z);
        ClonedChunkSection section = this.byPosition.getAndMoveToLast(key);

        if (section == null) {
            while (this.byPosition.size() >= MAX_CACHE_SIZE) {
                this.evictEntry(this.byPosition.removeFirst());
            }

            section = this.createSection(x, y, z);
        }

        section.setLastUsedTimestamp(this.time);
        section.acquireReference();

        return section;
    }

    private ClonedChunkSection createSection(int x, int y, int z) {
        ClonedChunkSection section = this.allocate();
        ChunkSectionPos pos = ChunkSectionPos.from(x, y, z);
        try {
            section.init(pos);
        } catch (Throwable t) {
            this.recycle(section);
            throw t;
        }
        section.setInCache(true);
        this.byPosition.putAndMoveToLast(pos.asLong(), section);

        return section;
    }

    public synchronized void invalidate(int x, int y, int z) {
        this.evictEntry(this.byPosition.remove(ChunkSectionPos.asLong(x, y, z)));
    }

    public synchronized void invalidateColumn(int x, int z) {
        for (int y = -1; y <= 16; y++) {
            this.evictEntry(this.byPosition.remove(ChunkSectionPos.asLong(x, y, z)));
        }
    }

    /** Safe from any thread. The reference is dropped the next time the owner of the cache lock drains the queue. */
    public void release(ClonedChunkSection section) {
        if (section != null) {
            this.released.add(section);
        }
    }

    private void drainReleased() {
        ClonedChunkSection section;
        while ((section = this.released.poll()) != null) {
            if (section.releaseReference() && !section.isInCache()) {
                this.recycle(section);
            }
        }
    }

    private void evictEntry(ClonedChunkSection section) {
        if (section == null) {
            return;
        }
        section.setInCache(false);
        if (section.getReferenceCount() <= 0) {
            this.recycle(section);
        }
    }

    private void recycle(ClonedChunkSection section) {
        section.clearReferencesForPool();
        if (Config.isActive(Option.CHUNK_SECTION_POOLING) && this.pool.size() < MAX_POOL_SIZE) {
            this.pool.addLast(section);
        }
    }

    private ClonedChunkSection allocate() {
        if (Config.isActive(Option.CHUNK_SECTION_POOLING)) {
            if (this.pool.isEmpty()) {
                this.drainReleased();
            }
            ClonedChunkSection pooled = this.pool.pollFirst();
            if (pooled != null) {
                return pooled;
            }
        }
        return new ClonedChunkSection(this, this.world);
    }

    private static long getMonotonicTimeSource() {
        // Should be monotonic in JDK 17 on sane platforms...
        return System.nanoTime();
    }
}
