package org.texboobcat.tessellate.compat.ironsspellbooks;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * Concurrent replacements for the server-wide collections in which Iron's Spells keeps spell state.
 */
public final class SharedSpellState {

    private SharedSpellState() {
    }

    public static <K, V> HashMap<K, V> map() {
        return new SharedHashMap<>(UnaryOperator.identity());
    }

    public static <K, E> HashMap<K, HashSet<E>> mapOfHashSets() {
        return new SharedHashMap<>(SharedHashSet::new);
    }

    public static <K, E> HashMap<K, Set<E>> mapOfSets() {
        return new SharedHashMap<>(SharedHashSet::new);
    }

    public static <K, L, V> HashMap<K, HashMap<L, V>> mapOfMaps() {
        return new SharedHashMap<>(map -> {
            HashMap<L, V> shared = map();
            shared.putAll(map);
            return shared;
        });
    }

    /** Atomic, so that {@link #removeIfEmpty} cannot drop the set in between. */
    public static <K, E> Set<E> addTo(Map<K, Set<E>> map, K key, E element) {
        return map.compute(key, (same, old) -> {
            Set<E> set = old == null ? new SharedHashSet<>(Set.of()) : old;
            set.add(element);
            return set;
        });
    }

    public static <K, E> void removeIfEmpty(Map<K, Set<E>> map, K key) {
        map.computeIfPresent(key, (same, set) -> set.isEmpty() ? null : set);
    }

    public static <K, E> HashMap<K, List<E>> mapOfLists() {
        return new SharedHashMap<>(Collections::synchronizedList);
    }

    public static <E> ArrayList<E> list() {
        return new SharedArrayList<>();
    }

    public static <E> PriorityQueue<E> expirations(PriorityQueue<E> old) {
        return new ExpirationQueue<>(old.comparator());
    }

    public static HashMap<UUID, Integer> knockbackImmunes() {
        return new KnockbackImmunes();
    }
}
