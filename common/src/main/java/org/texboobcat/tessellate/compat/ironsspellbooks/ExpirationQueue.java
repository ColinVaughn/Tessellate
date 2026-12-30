package org.texboobcat.tessellate.compat.ironsspellbooks;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Expiration times of summons. The main thread calls {@code isEmpty} and then expects {@code peek}
 * to return an element, so removals by regions are deferred to the next {@code isEmpty}.
 */
final class ExpirationQueue<E> extends PriorityQueue<E> {

    private static final long serialVersionUID = 1L;

    private final transient List<Object> removed = new ArrayList<>();

    ExpirationQueue(Comparator<? super E> order) {
        super(order);
    }

    @Override
    public synchronized boolean isEmpty() {
        this.removed.forEach(super::remove);
        this.removed.clear();
        return super.isEmpty();
    }

    @Override
    public synchronized boolean remove(Object element) {
        return this.removed.add(element);
    }

    @Override
    public synchronized boolean offer(E element) {
        return super.offer(element);
    }

    @Override
    public synchronized E peek() {
        return super.peek();
    }

    @Override
    public synchronized E poll() {
        return super.poll();
    }

    @Override
    @SuppressWarnings("unchecked")
    public synchronized Iterator<E> iterator() {
        return (Iterator<E>) Arrays.asList(super.toArray()).iterator();
    }
}
