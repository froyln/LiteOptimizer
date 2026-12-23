package dev.froyln.liteoptimizer.ai;

import java.util.AbstractSet;
import java.util.Arrays;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Spliterator;
import java.util.Spliterators;

/**
 * Insertion-order-preserving array-backed {@link java.util.Set} replacing {@code LinkedHashSet}
 * inside {@code EntityAITasks} so per-tick goal evaluation and compatibility checks avoid iterator
 * allocations and hash-node indirection while preserving exact {@code Set} semantics for mods.
 */
public final class FastTaskSet extends AbstractSet<Object> {
    private Object[] elements;
    private int size;
    private int modCount;

    public FastTaskSet(int initialCapacity) {
        this.elements = new Object[Math.max(4, initialCapacity)];
    }

    public Object[] rawElements() {
        return this.elements;
    }

    public int fastSize() {
        return this.size;
    }

    public int modCount() {
        return this.modCount;
    }

    public int indexOfIdentity(Object o) {
        Object[] arr = this.elements;
        int len = this.size;
        for (int i = 0; i < len; i++) {
            if (arr[i] == o) {
                return i;
            }
        }
        return -1;
    }

    public Object getAt(int index) {
        return this.elements[index];
    }

    public void removeAt(int index) {
        if (index < 0 || index >= this.size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + this.size);
        }
        int newSize = this.size - 1;
        int move = newSize - index;
        if (move > 0) {
            System.arraycopy(this.elements, index + 1, this.elements, index, move);
        }
        this.elements[newSize] = null;
        this.size = newSize;
        this.modCount++;
    }

    public boolean addUnique(Object e) {
        Object[] arr = this.elements;
        int len = this.size;
        for (int i = 0; i < len; i++) {
            Object cur = arr[i];
            if (cur == e || Objects.equals(cur, e)) {
                return false;
            }
        }
        if (len == arr.length) {
            arr = Arrays.copyOf(arr, Math.max(4, arr.length << 1));
            this.elements = arr;
        }
        arr[len] = e;
        this.size = len + 1;
        this.modCount++;
        return true;
    }

    public boolean removeIdentity(Object o) {
        Object[] arr = this.elements;
        int len = this.size;
        for (int i = 0; i < len; i++) {
            if (arr[i] == o) {
                this.removeAt(i);
                return true;
            }
        }
        return false;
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
        Object[] arr = this.elements;
        int len = this.size;
        for (int i = 0; i < len; i++) {
            Object cur = arr[i];
            if (cur == o || Objects.equals(cur, o)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean add(Object e) {
        return this.addUnique(e);
    }

    @Override
    public boolean remove(Object o) {
        Object[] arr = this.elements;
        int len = this.size;
        for (int i = 0; i < len; i++) {
            Object cur = arr[i];
            if (cur == o || Objects.equals(cur, o)) {
                this.removeAt(i);
                return true;
            }
        }
        return false;
    }

    @Override
    public void clear() {
        if (this.size > 0) {
            Arrays.fill(this.elements, 0, this.size, null);
            this.size = 0;
            this.modCount++;
        }
    }

    @Override
    public Spliterator<Object> spliterator() {
        return Spliterators.spliterator(this, Spliterator.ORDERED | Spliterator.DISTINCT);
    }

    @Override
    public Iterator<Object> iterator() {
        return new TaskIterator();
    }

    private final class TaskIterator implements Iterator<Object> {
        private int cursor;
        private int lastRet = -1;
        private int expectedModCount = FastTaskSet.this.modCount;

        @Override
        public boolean hasNext() {
            return this.cursor < FastTaskSet.this.size;
        }

        @Override
        public Object next() {
            if (FastTaskSet.this.modCount != this.expectedModCount) {
                throw new ConcurrentModificationException();
            }
            int i = this.cursor;
            if (i >= FastTaskSet.this.size) {
                throw new NoSuchElementException();
            }
            this.lastRet = i;
            this.cursor = i + 1;
            return FastTaskSet.this.elements[i];
        }

        @Override
        public void remove() {
            if (this.lastRet < 0) {
                throw new IllegalStateException();
            }
            if (FastTaskSet.this.modCount != this.expectedModCount || this.lastRet >= FastTaskSet.this.size) {
                throw new ConcurrentModificationException();
            }
            FastTaskSet.this.removeAt(this.lastRet);
            this.cursor = this.lastRet;
            this.lastRet = -1;
            this.expectedModCount = FastTaskSet.this.modCount;
        }
    }
}
