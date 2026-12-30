package org.texboobcat.tessellate.compat.lithium;

import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;

/** The set of a {@code LithiumInterner}. Only the two methods the interner calls are locked. */
public final class LockedHashSet<K> extends ObjectOpenHashSet<K> {

    @Override
    public synchronized K addOrGet(K value) {
        return super.addOrGet(value);
    }

    @Override
    public synchronized boolean remove(Object value) {
        return super.remove(value);
    }
}
