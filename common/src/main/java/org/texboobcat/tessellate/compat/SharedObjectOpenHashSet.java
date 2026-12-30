package org.texboobcat.tessellate.compat;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectSpliterator;
import it.unimi.dsi.fastutil.objects.ObjectSpliterators;

import java.util.Collection;
import java.util.NoSuchElementException;
import java.util.Spliterator;
import java.util.function.Consumer;

/**
 * For fields declared as ObjectOpenHashSet, where {@link ConcurrentObjectSet} does not fit. Access
 * is synchronized and iteration uses a copy. Methods specific to the open hash set, such as trim,
 * are not covered.
 */
public final class SharedObjectOpenHashSet<K> extends ObjectOpenHashSet<K> {

    public SharedObjectOpenHashSet(Collection<? extends K> initial) {
        super(initial);
    }

    @Override
    public synchronized boolean add(K element) {
        return super.add(element);
    }

    @Override
    public synchronized boolean addAll(Collection<? extends K> elements) {
        return super.addAll(elements);
    }

    @Override
    public synchronized boolean remove(Object element) {
        return super.remove(element);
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
    public synchronized void clear() {
        super.clear();
    }

    @Override
    public ObjectIterator<K> iterator() {
        ObjectIterator<K> copy = copy().iterator();
        return new ObjectIterator<>() {
            private K last;
            private boolean removable;

            @Override
            public boolean hasNext() {
                return copy.hasNext();
            }

            @Override
            public K next() {
                this.last = copy.next();
                this.removable = true;
                return this.last;
            }

            @Override
            public void remove() {
                if (!this.removable) {
                    throw new NoSuchElementException();
                }
                this.removable = false;
                removeSame(this.last);
            }
        };
    }

    // By identity: an element's hash may have changed since it was added, which the open hash set's
    // own iterator tolerates too.
    private synchronized void removeSame(K element) {
        for (ObjectIterator<K> each = super.iterator(); each.hasNext();) {
            if (each.next() == element) {
                each.remove();
                return;
            }
        }
    }

    @Override
    public void forEach(Consumer<? super K> action) {
        copy().forEach(action);
    }

    @Override
    public ObjectSpliterator<K> spliterator() {
        ObjectArrayList<K> copy = copy();
        return ObjectSpliterators.asSpliterator(copy.iterator(), copy.size(), Spliterator.DISTINCT);
    }

    @Override
    public Object[] toArray() {
        return copy().toArray();
    }

    @Override
    public <T> T[] toArray(T[] array) {
        return copy().toArray(array);
    }

    private synchronized ObjectArrayList<K> copy() {
        ObjectArrayList<K> copy = new ObjectArrayList<>(super.size());
        super.forEach(copy::add);
        return copy;
    }
}
