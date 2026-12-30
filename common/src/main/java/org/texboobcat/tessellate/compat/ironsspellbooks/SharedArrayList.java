package org.texboobcat.tessellate.compat.ironsspellbooks;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.Spliterator;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Iterates over a copy, as regions change it while the main thread iterates. */
final class SharedArrayList<E> extends ArrayList<E> {

    private static final long serialVersionUID = 1L;

    @Override
    public synchronized boolean add(E element) {
        return super.add(element);
    }

    @Override
    public synchronized boolean addAll(Collection<? extends E> elements) {
        return super.addAll(elements);
    }

    @Override
    public synchronized boolean remove(Object element) {
        return super.remove(element);
    }

    @Override
    public synchronized boolean removeAll(Collection<?> elements) {
        return super.removeAll(elements);
    }

    @Override
    public synchronized boolean removeIf(Predicate<? super E> filter) {
        return super.removeIf(filter);
    }

    @Override
    public synchronized void clear() {
        super.clear();
    }

    @Override
    public synchronized boolean contains(Object element) {
        return super.contains(element);
    }

    @Override
    public synchronized int size() {
        return super.size();
    }

    @Override
    public synchronized boolean isEmpty() {
        return super.isEmpty();
    }

    @Override
    public synchronized Object[] toArray() {
        return super.toArray();
    }

    @Override
    public synchronized <T> T[] toArray(T[] array) {
        return super.toArray(array);
    }

    @Override
    public Iterator<E> iterator() {
        return this.copy().iterator();
    }

    @Override
    public Spliterator<E> spliterator() {
        return this.copy().spliterator();
    }

    @Override
    public void forEach(Consumer<? super E> action) {
        this.copy().forEach(action);
    }

    @SuppressWarnings("unchecked")
    private Collection<E> copy() {
        return (Collection<E>) Arrays.asList(this.toArray());
    }
}
