package org.texboobcat.tessellate.compat;

import it.unimi.dsi.fastutil.objects.AbstractObjectSet;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ObjectIterators;

import java.util.Collection;
import java.util.Iterator;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Replaces a mod's ObjectOpenHashSet, whose iterator fails if the set changes during iteration. */
public final class ConcurrentObjectSet<K> extends AbstractObjectSet<K> {

    private final Set<K> elements = ConcurrentHashMap.newKeySet();

    public ConcurrentObjectSet(Collection<? extends K> initial) {
        this.elements.addAll(initial);
    }

    @Override
    public ObjectIterator<K> iterator() {
        return ObjectIterators.asObjectIterator(this.elements.iterator());
    }

    /** Iterates the elements also present in {@code all}. Removing one removes it from both. */
    public ObjectIterator<K> partOf(Set<K> all) {
        this.elements.removeIf(element -> !all.contains(element));
        Iterator<K> each = this.elements.iterator();
        return new ObjectIterator<>() {
            private K last;

            @Override
            public boolean hasNext() {
                return each.hasNext();
            }

            @Override
            public K next() {
                this.last = each.next();
                return this.last;
            }

            @Override
            public void remove() {
                each.remove();
                all.remove(this.last);
            }
        };
    }

    @Override
    public int size() {
        return this.elements.size();
    }

    @Override
    public boolean isEmpty() {
        return this.elements.isEmpty();
    }

    // ObjectOpenHashSet accepts null lookups; the concurrent set does not.
    @Override
    public boolean contains(Object element) {
        return element != null && this.elements.contains(element);
    }

    @Override
    public boolean add(K element) {
        return this.elements.add(element);
    }

    @Override
    public boolean remove(Object element) {
        return element != null && this.elements.remove(element);
    }

    @Override
    public void clear() {
        this.elements.clear();
    }
}
