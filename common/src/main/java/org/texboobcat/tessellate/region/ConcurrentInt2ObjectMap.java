package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.objects.AbstractObjectCollection;
import it.unimi.dsi.fastutil.objects.AbstractObjectSet;
import it.unimi.dsi.fastutil.objects.ObjectCollection;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ObjectIterators;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import it.unimi.dsi.fastutil.ints.AbstractInt2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;

import javax.annotation.Nullable;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

// An Int2ObjectMap that tolerates writes during iteration. fastutil's synchronized wrapper is not
// enough: the caller has to hold its lock across an iteration, which vanilla does not do when it
// walks the level's entities.
//
// Iterates in hash order, where vanilla's linked map keeps insertion order. A caller that takes the
// first match of an unsorted query can therefore pick a different entity.
public class ConcurrentInt2ObjectMap<V> extends AbstractInt2ObjectMap<V> {

    private record Walk(long changes, Object[] values) {
    }

    private final ConcurrentHashMap<Integer, V> backing = new ConcurrentHashMap<>();
    private final boolean walkedOften;
    private final AtomicLong changes = new AtomicLong();
    @Nullable
    private volatile Walk lastWalk;

    public ConcurrentInt2ObjectMap() {
        this(false);
    }

    /**
     * If {@code walkedOften}, caches the values in an array between changes. The backing map is
     * slow to iterate, especially once it has been large, because it never shrinks.
     */
    ConcurrentInt2ObjectMap(boolean walkedOften) {
        this.walkedOften = walkedOften;
    }

    private void changed() {
        if (this.walkedOften) {
            this.changes.incrementAndGet();
            this.lastWalk = null;
        }
    }

    // Read the change count before iterating, so an array that misses a change is never reused.
    @SuppressWarnings("unchecked")
    private V[] walk() {
        long now = this.changes.get();
        Walk walk = this.lastWalk;
        if (walk == null || walk.changes() != now) {
            walk = new Walk(now, this.backing.values().toArray());
            this.lastWalk = walk;
        }
        return (V[]) walk.values();
    }

    @Override
    public V get(int key) {
        V value = this.backing.get(key);
        return value == null ? this.defRetValue : value;
    }

    @Override
    public V put(int key, V value) {
        V previous = this.backing.put(key, value);
        this.changed();
        return previous == null ? this.defRetValue : previous;
    }

    @Override
    public V remove(int key) {
        V previous = this.backing.remove(key);
        this.changed();
        return previous == null ? this.defRetValue : previous;
    }

    @Override
    public boolean containsKey(int key) {
        return this.backing.containsKey(key);
    }

    @Override
    public boolean containsValue(Object value) {
        return this.backing.containsValue(value);
    }

    @Override
    public int size() {
        return this.backing.size();
    }

    @Override
    public boolean isEmpty() {
        return this.backing.isEmpty();
    }

    @Override
    public void clear() {
        this.backing.clear();
        this.changed();
    }

    // Deriving this from the entry set would allocate an entry per entity, and mob-cap counting
    // walks it every tick.
    @Override
    public ObjectCollection<V> values() {
        return new AbstractObjectCollection<>() {
            @Override
            public ObjectIterator<V> iterator() {
                return backing.isEmpty()
                    ? ObjectIterators.emptyIterator()
                    : walkedOften ? ObjectIterators.wrap(walk())
                    : ObjectIterators.asObjectIterator(backing.values().iterator());
            }

            @Override
            public int size() {
                return backing.size();
            }
        };
    }

    @Override
    public ObjectSet<Int2ObjectMap.Entry<V>> int2ObjectEntrySet() {
        return new AbstractObjectSet<>() {
            @Override
            public ObjectIterator<Int2ObjectMap.Entry<V>> iterator() {
                Iterator<Map.Entry<Integer, V>> entries = backing.entrySet().iterator();
                return new ObjectIterator<>() {
                    @Override
                    public boolean hasNext() {
                        return entries.hasNext();
                    }

                    @Override
                    public Int2ObjectMap.Entry<V> next() {
                        Map.Entry<Integer, V> entry = entries.next();
                        return new BasicEntry<>(entry.getKey().intValue(), entry.getValue());
                    }
                };
            }

            @Override
            public int size() {
                return backing.size();
            }
        };
    }
}
