package org.texboobcat.tessellate.compat.lithium;

import it.unimi.dsi.fastutil.longs.Long2ReferenceOpenHashMap;
import org.texboobcat.tessellate.region.SharedReadLong2ObjectMap;

/**
 * Lock-free reads, as every game event looks up the chunks around it here. Lithium's field has the
 * superclass type, which keeps a copy for all other methods.
 */
public final class SharedReadReferenceMap<V> extends Long2ReferenceOpenHashMap<V> {

    private final SharedReadLong2ObjectMap<V> shared = new SharedReadLong2ObjectMap<>();

    @Override
    public V get(long key) {
        return this.shared.get(key);
    }

    @Override
    public synchronized V put(long key, V value) {
        this.shared.put(key, value);
        return super.put(key, value);
    }

    @Override
    public synchronized V remove(long key) {
        this.shared.remove(key);
        return super.remove(key);
    }
}
