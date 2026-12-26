package org.texboobcat.tessellate.compat.quark;

import com.google.common.collect.MapMaker;
import org.jetbrains.annotations.NotNull;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;

public class ConcurrentWeakHashMap<K, V> extends WeakHashMap<K, V> {
    private final ConcurrentMap<K, V> map = new MapMaker().weakKeys().makeMap();

    @Override public V get(Object key) { return map.get(key); }
    @Override public V put(K key, V value) { return map.put(key, value); }
    @Override public V remove(Object key) { return map.remove(key); }
    @Override public boolean containsKey(Object key) { return map.containsKey(key); }
    @Override public int size() { return map.size(); }
    @Override public boolean isEmpty() { return map.isEmpty(); }
    @Override public void clear() { map.clear(); }
    @Override public Set<Map.Entry<K, V>> entrySet() { return map.entrySet(); }
    @Override public Set<K> keySet() { return map.keySet(); }
    @Override public Collection<V> values() { return map.values(); }
    @Override public void putAll(Map<? extends K, ? extends V> m) {map.putAll(m); }
    @Override public V computeIfAbsent(K key, @NotNull Function<? super K, ? extends V> mappingFunction) {return map.computeIfAbsent(key, mappingFunction); }
    @Override public V computeIfPresent(K key, @NotNull BiFunction<? super K, ? super V, ? extends V> remappingFunction) {return map.computeIfPresent(key, remappingFunction); }
    @Override public V getOrDefault(Object key, V defaultValue) {return map.getOrDefault(key, defaultValue); }
    @Override public void forEach(BiConsumer<? super K, ? super V> action) {map.forEach(action); }
}
