package org.texboobcat.tessellate.compat.ironsspellbooks;

import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.Spliterator;
import java.util.concurrent.ConcurrentHashMap;

/** A concurrent set for fields that Iron's Spells declares as {@code HashSet}. */
final class SharedHashSet<E> extends HashSet<E> {

    private static final long serialVersionUID = 1L;

    private final Set<E> shared = ConcurrentHashMap.newKeySet();

    SharedHashSet(Collection<E> elements) {
        super(0);
        this.shared.addAll(elements);
    }

    @Override
    public boolean add(E element) {
        return this.shared.add(element);
    }

    @Override
    public boolean remove(Object element) {
        return this.shared.remove(element);
    }

    @Override
    public boolean contains(Object element) {
        return this.shared.contains(element);
    }

    @Override
    public void clear() {
        this.shared.clear();
    }

    @Override
    public int size() {
        return this.shared.size();
    }

    @Override
    public boolean isEmpty() {
        return this.shared.isEmpty();
    }

    @Override
    public Iterator<E> iterator() {
        return this.shared.iterator();
    }

    @Override
    public Spliterator<E> spliterator() {
        return this.shared.spliterator();
    }

    @Override
    public Object[] toArray() {
        return this.shared.toArray();
    }

    @Override
    public <T> T[] toArray(T[] array) {
        return this.shared.toArray(array);
    }
}
