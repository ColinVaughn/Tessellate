package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.longs.AbstractLong2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import it.unimi.dsi.fastutil.objects.ObjectSets;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReferenceArray;

// Lock-free, unboxed reads; synchronized writes. A slot's key never changes while its table is in
// use, so a reader that sees a value also sees the right key. Removing leaves a marker, and growing
// publishes a new table.
public final class SharedReadLong2ObjectMap<V> extends AbstractLong2ObjectMap<V> {

    private static final Object REMOVED = new Object();
    private static final int SMALLEST = 16;

    private static final class Table {
        private final long[] keys;
        private final AtomicReferenceArray<Object> values;
        private final int mask;
        // Includes removed entries.
        private int used;

        private Table(int capacity) {
            this.keys = new long[capacity];
            this.values = new AtomicReferenceArray<>(capacity);
            this.mask = capacity - 1;
        }

        private int slotOf(long key) {
            int slot = (int) HashCommon.mix(key) & this.mask;
            while (this.values.getAcquire(slot) != null && this.keys[slot] != key) {
                slot = slot + 1 & this.mask;
            }
            return slot;
        }

        @Nullable
        private Object read(long key) {
            int slot = (int) HashCommon.mix(key) & this.mask;
            while (true) {
                Object value = this.values.getAcquire(slot);
                if (value == null) {
                    return null;
                }
                if (this.keys[slot] == key) {
                    return value == REMOVED ? null : value;
                }
                slot = slot + 1 & this.mask;
            }
        }

        private void write(int slot, long key, Object value) {
            if (this.values.getPlain(slot) == null) {
                this.keys[slot] = key;
                this.used++;
            }
            this.values.setRelease(slot, value);
        }
    }

    private volatile Table table = new Table(SMALLEST);
    private volatile int size;

    @Override
    @SuppressWarnings("unchecked")
    public V get(long key) {
        Object value = this.table.read(key);
        return value == null ? this.defRetValue : (V) value;
    }

    @Override
    public boolean containsKey(long key) {
        return this.table.read(key) != null;
    }

    @Override
    public synchronized V put(long key, V value) {
        Objects.requireNonNull(value);
        Table current = this.table;
        int slot = current.slotOf(key);
        Object before = current.values.getPlain(slot);
        if (before == null && (current.used + 1) * 2 > current.mask) {
            current = rebuilt(current);
            this.table = current;
            slot = current.slotOf(key);
        }
        current.write(slot, key, value);
        return replaced(before, 1);
    }

    @Override
    public synchronized V remove(long key) {
        Table current = this.table;
        int slot = current.slotOf(key);
        Object before = current.values.getPlain(slot);
        if (before != null) {
            current.write(slot, key, REMOVED);
        }
        return replaced(before, 0);
    }

    @SuppressWarnings("unchecked")
    private V replaced(@Nullable Object before, int entriesNow) {
        boolean wasThere = before != null && before != REMOVED;
        this.size += entriesNow - (wasThere ? 1 : 0);
        return wasThere ? (V) before : this.defRetValue;
    }

    private Table rebuilt(Table old) {
        Table grown = new Table(HashCommon.nextPowerOfTwo(Math.max(SMALLEST, (this.size + 1) * 4)));
        for (int i = 0; i <= old.mask; i++) {
            Object value = old.values.getPlain(i);
            if (value != null && value != REMOVED) {
                grown.write(grown.slotOf(old.keys[i]), old.keys[i], value);
            }
        }
        return grown;
    }

    @Override
    public synchronized void clear() {
        this.table = new Table(SMALLEST);
        this.size = 0;
    }

    @Override
    public int size() {
        return this.size;
    }

    @Override
    @SuppressWarnings("unchecked")
    public synchronized ObjectSet<Long2ObjectMap.Entry<V>> long2ObjectEntrySet() {
        Table current = this.table;
        List<Long2ObjectMap.Entry<V>> entries = new ObjectArrayList<>(this.size);
        for (int i = 0; i <= current.mask; i++) {
            Object value = current.values.getPlain(i);
            if (value != null && value != REMOVED) {
                entries.add(new BasicEntry<>(current.keys[i], (V) value));
            }
        }
        return ObjectSets.unmodifiable(new ObjectOpenHashSet<>(entries));
    }
}
