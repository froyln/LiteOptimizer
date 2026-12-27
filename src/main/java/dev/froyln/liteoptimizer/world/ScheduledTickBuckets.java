package dev.froyln.liteoptimizer.world;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Iterator;
import java.util.NavigableSet;
import java.util.Spliterator;
import java.util.TreeMap;
import java.util.TreeSet;
import net.minecraft.world.NextTickListEntry;

/**
 * WorldServer's field is a concrete TreeSet. Its hot operations need only the first entry,
 * size, insertion and removal. Keep one ordered node per (time, priority) and append entries
 * in creation order. The separate vanilla hash set still owns block/position uniqueness.
 *
 * A mod requesting a live view or iterator must see subsequent edits. Permanently switch
 * to the inherited tree before handing one out. This also covers vanilla chunk saves when
 * the independent per-chunk lookup option is off.
 */
public final class ScheduledTickBuckets extends TreeSet<NextTickListEntry> {
    private static final long serialVersionUID = 1L;
    private static final class Key implements Comparable<Key> {
        private long time;
        private int priority;

        Key set(NextTickListEntry e) {
            time = e.scheduledTime;
            priority = e.priority;
            return this;
        }

        @Override public int compareTo(Key other) {
            int order = Long.compare(time, other.time);
            return order != 0 ? order : Integer.compare(priority, other.priority);
        }
    }

    private final transient Key probe = new Key();
    private transient TreeMap<Key, ArrayDeque<NextTickListEntry>> buckets = new TreeMap<>();
    private transient int count;

    @Override
    public boolean add(NextTickListEntry entry) {
        if (buckets == null) return super.add(entry);
        // Vanilla compares priorities by subtraction. Don't reorder nonstandard priority
        // ranges that could overflow, or attempt to predict a mod's compareTo override.
        if (entry.getClass() != NextTickListEntry.class || entry.priority < -1073741824
                || entry.priority > 1073741823) {
            materialize();
            return super.add(entry);
        }
        ArrayDeque<NextTickListEntry> queue = buckets.get(probe.set(entry));
        if (queue == null) {
            queue = new ArrayDeque<>(4);
            buckets.put(new Key().set(entry), queue);
        } else if (queue.getLast().compareTo(entry) >= 0) {
            // An older entry reinserted by a mod must go back to its exact ID position.
            materialize();
            return super.add(entry);
        }
        queue.addLast(entry);
        count++;
        return true;
    }

    @Override
    public boolean remove(Object value) {
        if (buckets == null) return super.remove(value);
        NextTickListEntry entry = (NextTickListEntry) value;
        ArrayDeque<NextTickListEntry> queue = buckets.get(probe.set(entry));
        if (queue == null) return false;
        if (queue.getFirst().compareTo(entry) == 0) {
            queue.removeFirst();
            if (queue.isEmpty()) buckets.remove(probe);
        } else {
            Iterator<NextTickListEntry> it = queue.iterator();
            while (true) {
                if (!it.hasNext()) return false;
                if (it.next().compareTo(entry) == 0) {
                    it.remove();
                    break;
                }
            }
        }
        count--;
        return true;
    }

    @Override public NextTickListEntry first() {
        return buckets == null ? super.first() : buckets.get(buckets.firstKey()).getFirst();
    }

    @Override public int size() { return buckets == null ? super.size() : count; }
    @Override public boolean isEmpty() { return size() == 0; }

    @Override public void clear() {
        if (buckets == null) super.clear();
        else buckets.clear();
        count = 0;
    }

    private void materialize() {
        if (buckets == null) return;
        for (ArrayDeque<NextTickListEntry> queue : buckets.values()) {
            for (NextTickListEntry entry : queue) super.add(entry);
        }
        buckets = null;
    }

    @Override public Iterator<NextTickListEntry> iterator() { materialize(); return super.iterator(); }
    @Override public Iterator<NextTickListEntry> descendingIterator() { materialize(); return super.descendingIterator(); }
    @Override public NavigableSet<NextTickListEntry> descendingSet() { materialize(); return super.descendingSet(); }
    @Override public Spliterator<NextTickListEntry> spliterator() { materialize(); return super.spliterator(); }
    @Override public boolean contains(Object value) { materialize(); return super.contains(value); }
    @Override public boolean addAll(Collection<? extends NextTickListEntry> c) { materialize(); return super.addAll(c); }
    @Override public NextTickListEntry last() { materialize(); return super.last(); }
    @Override public NextTickListEntry pollFirst() { materialize(); return super.pollFirst(); }
    @Override public NextTickListEntry pollLast() { materialize(); return super.pollLast(); }
    @Override public NextTickListEntry lower(NextTickListEntry e) { materialize(); return super.lower(e); }
    @Override public NextTickListEntry higher(NextTickListEntry e) { materialize(); return super.higher(e); }
    @Override public NextTickListEntry floor(NextTickListEntry e) { materialize(); return super.floor(e); }
    @Override public NextTickListEntry ceiling(NextTickListEntry e) { materialize(); return super.ceiling(e); }
    @Override public Object clone() { materialize(); return super.clone(); }
    private Object writeReplace() { materialize(); return new TreeSet<>(this); }

    @Override public NavigableSet<NextTickListEntry> subSet(NextTickListEntry a, boolean ai, NextTickListEntry b, boolean bi) {
        materialize();
        return super.subSet(a, ai, b, bi);
    }

    @Override public NavigableSet<NextTickListEntry> headSet(NextTickListEntry e, boolean inclusive) {
        materialize();
        return super.headSet(e, inclusive);
    }

    @Override public NavigableSet<NextTickListEntry> tailSet(NextTickListEntry e, boolean inclusive) {
        materialize();
        return super.tailSet(e, inclusive);
    }
}
