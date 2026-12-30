package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.objects.AbstractObjectCollection;
import it.unimi.dsi.fastutil.objects.ObjectCollection;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import net.minecraft.world.phys.AABB;

import java.util.Collection;
import java.util.List;

/**
 * A level's parts by id, changed only by the main thread. On NeoForge its values can be searched by
 * position; elsewhere no part is a {@link PartIndex.Part}, and nothing iterates them.
 */
public final class PartMap<V> extends ConcurrentInt2ObjectMap<V> {

    // Up to this many, iterating is as fast as an index lookup.
    private static final int FEW = 4;

    private final PartIndex index = new PartIndex();
    private final Values<V> values = new Values<>(super.values(), this.index);
    // Main thread only.
    private int unindexed;

    public PartMap() {
        super(true);
    }

    @Override
    public V put(int key, V value) {
        V previous = super.put(key, value);
        if (previous != value) {
            forget(previous);
            if (value instanceof PartIndex.Part part) {
                this.index.add(part);
            } else {
                this.values.complete = ++this.unindexed == 0;
            }
        }
        return previous;
    }

    @Override
    public V remove(int key) {
        V previous = super.remove(key);
        forget(previous);
        return previous;
    }

    @Override
    public void clear() {
        List<V> all = List.copyOf(this.values);
        super.clear();
        all.forEach(this::forget);
    }

    private void forget(V value) {
        if (value instanceof PartIndex.Part part) {
            this.index.remove(part);
        } else if (value != null) {
            this.values.complete = --this.unindexed == 0;
        }
    }

    @Override
    public ObjectCollection<V> values() {
        return this.values;
    }

    /**
     * The parts whose boxes touch this one. Returns all parts if there are few or the index cannot
     * answer, so the caller must still compare boxes.
     */
    @SuppressWarnings("unchecked")
    public static <T> Collection<T> near(Collection<T> parts, AABB box) {
        if (parts instanceof Values<T> values && values.size() > FEW && values.complete) {
            List<PartIndex.Part> found = values.index.touching(box);
            if (found != null) {
                return (Collection<T>) found;
            }
        }
        return parts;
    }

    private static final class Values<V> extends AbstractObjectCollection<V> {
        private final ObjectCollection<V> all;
        private final PartIndex index;
        private volatile boolean complete = true;

        Values(ObjectCollection<V> all, PartIndex index) {
            this.all = all;
            this.index = index;
        }

        @Override
        public ObjectIterator<V> iterator() {
            return this.all.iterator();
        }

        @Override
        public int size() {
            return this.all.size();
        }
    }
}
