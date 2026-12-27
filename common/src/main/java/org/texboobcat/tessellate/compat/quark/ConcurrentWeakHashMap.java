package org.texboobcat.tessellate.compat.quark;

import com.google.common.collect.MapMaker;
import org.jetbrains.annotations.NotNull;

import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;

public class ConcurrentWeakHashMap<K, V> extends WeakHashMap<K, V> {
    private final ConcurrentMap<K, V> map = new MapMaker().weakKeys().makeMap();

    // Gone keys are removed here, so that only one thread gets each.
    public Set<Map.Entry<K, V>> entriesFor(K own, Predicate<? super K> gone) {
        List<Map.Entry<K, V>> entries = new ArrayList<>(1);
        for (Map.Entry<K, V> entry : this.map.entrySet()) {
            K key = entry.getKey();
            if (gone.test(key) ? this.map.remove(key, entry.getValue()) : key == own) {
                entries.add(entry);
            }
        }
        return new AbstractSet<>() {
            @Override
            public Iterator<Map.Entry<K, V>> iterator() {
                Iterator<Map.Entry<K, V>> each = entries.iterator();
                return new Iterator<>() {
                    private Map.Entry<K, V> last;

                    @Override
                    public boolean hasNext() {
                        return each.hasNext();
                    }

                    @Override
                    public Map.Entry<K, V> next() {
                        return this.last = each.next();
                    }

                    @Override
                    public void remove() {
                        each.remove();
                        ConcurrentWeakHashMap.this.map.remove(this.last.getKey(), this.last.getValue());
                    }
                };
            }

            @Override
            public int size() {
                return entries.size();
            }
        };
    }

    @Override public V get(Object key) { return map.get(key); }
    @Override public V put(K key, V value) { return map.put(key, value); }
    @Override public V putIfAbsent(K key, V value) { return map.putIfAbsent(key, value); }
    @Override public V remove(Object key) { return map.remove(key); }
    @Override public boolean remove(Object key, Object value) { return map.remove(key, value); }
    @Override public V replace(K key, V value) { return map.replace(key, value); }
    @Override public boolean replace(K key, V oldValue, V newValue) { return map.replace(key, oldValue, newValue); }
    @Override public void replaceAll(BiFunction<? super K, ? super V, ? extends V> function) { map.replaceAll(function); }
    @Override public boolean containsKey(Object key) { return map.containsKey(key); }
    @Override public boolean containsValue(Object value) { return map.containsValue(value); }
    @Override public int size() { return map.size(); }
    @Override public boolean isEmpty() { return map.isEmpty(); }
    @Override public void clear() { map.clear(); }
    @Override public Set<Map.Entry<K, V>> entrySet() { return map.entrySet(); }
    @Override public Set<K> keySet() { return map.keySet(); }
    @Override public Collection<V> values() { return map.values(); }
    @Override public void putAll(Map<? extends K, ? extends V> m) { map.putAll(m); }
    @Override public V computeIfAbsent(K key, @NotNull Function<? super K, ? extends V> mappingFunction) { return map.computeIfAbsent(key, mappingFunction); }
    @Override public V computeIfPresent(K key, @NotNull BiFunction<? super K, ? super V, ? extends V> remappingFunction) { return map.computeIfPresent(key, remappingFunction); }
    @Override public V compute(K key, @NotNull BiFunction<? super K, ? super V, ? extends V> remappingFunction) { return map.compute(key, remappingFunction); }
    @Override public V merge(K key, @NotNull V value, @NotNull BiFunction<? super V, ? super V, ? extends V> remappingFunction) { return map.merge(key, value, remappingFunction); }
    @Override public V getOrDefault(Object key, V defaultValue) { return map.getOrDefault(key, defaultValue); }
    @Override public void forEach(BiConsumer<? super K, ? super V> action) { map.forEach(action); }
}
