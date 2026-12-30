package org.texboobcat.tessellate.compat;

import it.unimi.dsi.fastutil.objects.AbstractObjectList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

/**
 * Replaces a static list that a mod fills in a method and returns to the caller, so two regions
 * never fill the same list.
 */
public final class PerThreadObjectList<K> extends AbstractObjectList<K> {

    private final ThreadLocal<ObjectArrayList<K>> lists = ThreadLocal.withInitial(ObjectArrayList::new);

    @Override
    public K get(int index) {
        return this.lists.get().get(index);
    }

    @Override
    public int size() {
        return this.lists.get().size();
    }

    @Override
    public void add(int index, K element) {
        this.lists.get().add(index, element);
    }

    @Override
    public K set(int index, K element) {
        return this.lists.get().set(index, element);
    }

    @Override
    public K remove(int index) {
        return this.lists.get().remove(index);
    }

    @Override
    public void clear() {
        this.lists.get().clear();
    }
}
