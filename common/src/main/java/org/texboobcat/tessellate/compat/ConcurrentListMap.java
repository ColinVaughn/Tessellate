package org.texboobcat.tessellate.compat;

import org.texboobcat.tessellate.compat.create.SharedCollections;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Replaces a mod's map of plain lists. Lists are copied on insertion into ones that are safe to
 * iterate while another region changes them.
 */
public final class ConcurrentListMap<K, E> extends ConcurrentHashMap<K, List<E>> {

    @Override
    public List<E> put(K key, List<E> list) {
        return super.put(key, shared(list));
    }

    @Override
    public List<E> putIfAbsent(K key, List<E> list) {
        List<E> present = get(key);
        return present != null ? present : super.putIfAbsent(key, shared(list));
    }

    private static <E> List<E> shared(List<E> list) {
        List<E> shared = new SharedCollections.QueueList<>();
        shared.addAll(list);
        return shared;
    }
}
