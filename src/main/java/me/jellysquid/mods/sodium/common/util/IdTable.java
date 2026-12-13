package me.jellysquid.mods.sodium.common.util;

import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;

import java.util.Arrays;
import java.util.BitSet;

public class IdTable<T> {
    private final IntArrayFIFOQueue freeIds = new IntArrayFIFOQueue();
    private final BitSet allocated = new BitSet();

    private T[] elements;
    private int nextId;

    @SuppressWarnings("unchecked")
    public IdTable(int capacity) {
        this.elements = (T[]) new Object[capacity];
    }

    public int add(T element) {
        int id = this.allocateId();

        if (id >= this.elements.length) {
            this.grow();
        }

        this.elements[id] = element;
        this.allocated.set(id);

        return id;
    }

    private void grow() {
        this.elements = Arrays.copyOf(this.elements, Math.max(1, this.elements.length * 2));
    }

    public void remove(int id) {
        if (!this.allocated.get(id)) {
            return;
        }

        this.allocated.clear(id);
        this.elements[id] = null;
        this.freeIds.enqueue(id);
    }

    private int allocateId() {
        if (!this.freeIds.isEmpty()) {
            return this.freeIds.dequeueInt();
        }

        return this.nextId++;
    }

    public T get(int id) {
        return this.elements[id];
    }

    public void set(int id, T value) {
        this.elements[id] = value;
    }

    public Object[] getElements() {
        return this.elements;
    }
}
