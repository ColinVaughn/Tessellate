package org.texboobcat.tessellate.compat.lithium;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** Lithium's set of loaded chunks. Only the methods Lithium calls are locked. */
public final class LockedLongSet extends LongOpenHashSet {

    @Override
    public synchronized boolean add(long value) {
        return super.add(value);
    }

    @Override
    public synchronized boolean remove(long value) {
        return super.remove(value);
    }

    @Override
    public synchronized boolean contains(long value) {
        return super.contains(value);
    }
}
