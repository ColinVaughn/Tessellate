package org.texboobcat.tessellate.compat.immersiveengineering;

import java.util.HashMap;

/** Keeps null values, which a ConcurrentHashMap cannot. Only lookups and insertions are locked. */
public final class LockedHashMap<K, V> extends HashMap<K, V> {

    private static final long serialVersionUID = 1L;

    @Override
    public synchronized boolean containsKey(Object key) {
        return super.containsKey(key);
    }

    @Override
    public synchronized V get(Object key) {
        return super.get(key);
    }

    @Override
    public synchronized V put(K key, V value) {
        return super.put(key, value);
    }
}
