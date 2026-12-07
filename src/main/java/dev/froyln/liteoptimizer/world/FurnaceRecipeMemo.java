package dev.froyln.liteoptimizer.world;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

/** A live recipe map with a memo scoped to one ordered snapshot of its mappings. */
public final class FurnaceRecipeMemo extends AbstractMap<ItemStack, ItemStack> {
    private final Map<ItemStack, ItemStack> recipes;
    private final Map<Item, Map<Integer, ItemStack>> memo = new IdentityHashMap<>();
    private List<Entry<ItemStack, ItemStack>> snapshot;

    /** Takes ownership of the unexposed vanilla map and preserves its iteration order. */
    public FurnaceRecipeMemo(Map<ItemStack, ItemStack> recipes) {
        this.recipes = recipes;
    }

    public ItemStack lookup(ItemStack input) {
        Item item = input.getItem();
        int metadata = input.getMetadata();
        for (;;) {
            List<Entry<ItemStack, ItemStack>> current;
            synchronized (this) {
                Map<Integer, ItemStack> byMeta = this.memo.get(item);
                if (byMeta != null) {
                    ItemStack hit = byMeta.get(metadata);
                    if (hit != null || byMeta.containsKey(metadata)) {
                        return hit;
                    }
                }
                if (this.snapshot == null) {
                    this.snapshot = new ArrayList<>(this.recipes.size());
                    for (Entry<ItemStack, ItemStack> entry : this.recipes.entrySet()) {
                        this.snapshot.add(new SimpleImmutableEntry<>(entry));
                    }
                }
                current = this.snapshot;
            }

            // Vanilla takes the first matching entry, including wildcard recipe metadata.
            ItemStack result = ItemStack.EMPTY;
            for (Entry<ItemStack, ItemStack> entry : current) {
                ItemStack key = entry.getKey();
                if (key.getItem() == item && (key.getMetadata() == 32767 || key.getMetadata() == metadata)) {
                    result = entry.getValue();
                    break;
                }
            }

            synchronized (this) {
                // Discard a scan if either thread changed the map since this snapshot was acquired.
                if (current == this.snapshot) {
                    Map<Integer, ItemStack> byMeta = this.memo.computeIfAbsent(item, ignored -> new HashMap<>());
                    byMeta.put(metadata, result);
                    return result;
                }
            }
        }
    }

    private void invalidate() {
        this.snapshot = null;
        this.memo.clear();
    }

    @Override
    public synchronized int size() {
        return this.recipes.size();
    }

    @Override
    public synchronized boolean containsKey(Object key) {
        return this.recipes.containsKey(key);
    }

    @Override
    public synchronized ItemStack get(Object key) {
        return this.recipes.get(key);
    }

    @Override
    public synchronized ItemStack put(ItemStack key, ItemStack value) {
        ItemStack previous = this.recipes.put(key, value);
        this.invalidate();
        return previous;
    }

    @Override
    public synchronized ItemStack remove(Object key) {
        ItemStack previous = this.recipes.remove(key);
        this.invalidate();
        return previous;
    }

    @Override
    public synchronized void clear() {
        this.recipes.clear();
        this.invalidate();
    }

    // AbstractMap's key and value views, and the Java 8 Map defaults, mutate through
    // put/remove or these live entries and iterators. Never expose a raw backing entry.
    private final Set<Entry<ItemStack, ItemStack>> entries = new AbstractSet<Entry<ItemStack, ItemStack>>() {
        @Override
        public int size() {
            return FurnaceRecipeMemo.this.size();
        }

        @Override
        public void clear() {
            FurnaceRecipeMemo.this.clear();
        }

        @Override
        public Iterator<Entry<ItemStack, ItemStack>> iterator() {
            Iterator<Entry<ItemStack, ItemStack>> delegate;
            synchronized (FurnaceRecipeMemo.this) {
                delegate = FurnaceRecipeMemo.this.recipes.entrySet().iterator();
            }
            return new Iterator<Entry<ItemStack, ItemStack>>() {
                @Override
                public boolean hasNext() {
                    synchronized (FurnaceRecipeMemo.this) {
                        return delegate.hasNext();
                    }
                }

                @Override
                public Entry<ItemStack, ItemStack> next() {
                    synchronized (FurnaceRecipeMemo.this) {
                        return new LiveEntry(delegate.next());
                    }
                }

                @Override
                public void remove() {
                    synchronized (FurnaceRecipeMemo.this) {
                        delegate.remove();
                        FurnaceRecipeMemo.this.invalidate();
                    }
                }
            };
        }
    };

    @Override
    public Set<Entry<ItemStack, ItemStack>> entrySet() {
        return this.entries;
    }

    private final class LiveEntry implements Entry<ItemStack, ItemStack> {
        private final Entry<ItemStack, ItemStack> delegate;

        LiveEntry(Entry<ItemStack, ItemStack> delegate) {
            this.delegate = delegate;
        }

        @Override
        public ItemStack getKey() {
            return this.delegate.getKey();
        }

        @Override
        public ItemStack getValue() {
            synchronized (FurnaceRecipeMemo.this) {
                return this.delegate.getValue();
            }
        }

        @Override
        public ItemStack setValue(ItemStack value) {
            synchronized (FurnaceRecipeMemo.this) {
                ItemStack previous = this.delegate.setValue(value);
                FurnaceRecipeMemo.this.invalidate();
                return previous;
            }
        }

        @Override
        public boolean equals(Object other) {
            return new SimpleImmutableEntry<>(this).equals(other);
        }

        @Override
        public int hashCode() {
            return new SimpleImmutableEntry<>(this).hashCode();
        }
    }
}
