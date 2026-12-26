package dev.froyln.liteoptimizer.world;

import java.util.AbstractSet;
import java.util.Arrays;
import java.util.Iterator;
import java.util.NoSuchElementException;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import net.minecraft.util.math.ChunkPos;

/**
 * Allocation-minimizing {@link java.util.Set} of {@link ChunkPos} backed by a primitive
 * {@link LongOpenHashSet}, a dense insertion-ordered array, and a bounded canonical cache.
 */
public final class ChunkPosSet extends AbstractSet<ChunkPos> {
    private static final int INITIAL_CAPACITY = 512;
    private static final int MAX_CANONICAL_CACHE = 4096;

    private final LongOpenHashSet keys = new LongOpenHashSet(INITIAL_CAPACITY);
    private final Long2ObjectOpenHashMap<ChunkPos> canonicalCache = new Long2ObjectOpenHashMap<ChunkPos>(INITIAL_CAPACITY);
    private ChunkPos[] elements = new ChunkPos[INITIAL_CAPACITY];
    private int size;

    public ChunkPos intern(int x, int z) {
        long key = ChunkPos.asLong(x, z);
        ChunkPos cached = this.canonicalCache.get(key);
        if (cached != null) {
            return cached;
        }
        ChunkPos created = new ChunkPos(x, z);
        if (this.canonicalCache.size() < MAX_CANONICAL_CACHE) {
            this.canonicalCache.put(key, created);
        }
        return created;
    }

    @Override
    public int size() {
        return this.size;
    }

    @Override
    public boolean isEmpty() {
        return this.size == 0;
    }

    @Override
    public boolean contains(Object o) {
        if (!(o instanceof ChunkPos)) {
            return false;
        }
        ChunkPos pos = (ChunkPos) o;
        return this.keys.contains(ChunkPos.asLong(pos.x, pos.z));
    }

    @Override
    public boolean add(ChunkPos pos) {
        if (pos == null) {
            throw new NullPointerException("ChunkPos");
        }
        long key = ChunkPos.asLong(pos.x, pos.z);
        if (!this.keys.add(key)) {
            return false;
        }
        if (this.size == this.elements.length) {
            this.elements = Arrays.copyOf(this.elements, this.elements.length << 1);
        }
        this.elements[this.size++] = pos;
        return true;
    }

    @Override
    public boolean remove(Object o) {
        if (!(o instanceof ChunkPos)) {
            return false;
        }
        ChunkPos pos = (ChunkPos) o;
        long key = ChunkPos.asLong(pos.x, pos.z);
        if (!this.keys.remove(key)) {
            return false;
        }
        for (int i = 0; i < this.size; i++) {
            ChunkPos cur = this.elements[i];
            if (cur != null && cur.x == pos.x && cur.z == pos.z) {
                int moved = this.size - i - 1;
                if (moved > 0) {
                    System.arraycopy(this.elements, i + 1, this.elements, i, moved);
                }
                this.elements[--this.size] = null;
                break;
            }
        }
        return true;
    }

    @Override
    public void clear() {
        this.keys.clear();
        Arrays.fill(this.elements, 0, this.size, null);
        this.size = 0;
        if (this.canonicalCache.size() >= MAX_CANONICAL_CACHE) {
            this.canonicalCache.clear();
        }
    }

    @Override
    public Iterator<ChunkPos> iterator() {
        return new Iterator<ChunkPos>() {
            private int cursor;
            private int lastRet = -1;

            @Override
            public boolean hasNext() {
                return this.cursor < ChunkPosSet.this.size;
            }

            @Override
            public ChunkPos next() {
                if (this.cursor >= ChunkPosSet.this.size) {
                    throw new NoSuchElementException();
                }
                this.lastRet = this.cursor;
                return ChunkPosSet.this.elements[this.cursor++];
            }

            @Override
            public void remove() {
                if (this.lastRet < 0) {
                    throw new IllegalStateException();
                }
                ChunkPos removed = ChunkPosSet.this.elements[this.lastRet];
                ChunkPosSet.this.remove(removed);
                this.cursor = this.lastRet;
                this.lastRet = -1;
            }
        };
    }
}
