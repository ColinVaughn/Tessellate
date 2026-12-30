package org.texboobcat.tessellate.compat.ironsspellbooks;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * A concurrent map for fields that Iron's Spells declares as {@code HashMap}. Collections stored as
 * values are replaced by shared ones. Null keys, which the mod uses for a portal's missing end, are
 * ignored.
 */
class SharedHashMap<K, V> extends HashMap<K, V> {

    private static final long serialVersionUID = 1L;

    private final Map<K, V> shared = new ConcurrentHashMap<>();
    private final transient UnaryOperator<V> shareValue;

    SharedHashMap(UnaryOperator<V> shareValue) {
        super(0);
        this.shareValue = shareValue;
    }

    @Override
    public V put(K key, V value) {
        return key == null ? null : this.shared.put(key, this.shareValue.apply(value));
    }

    @Override
    public void putAll(Map<? extends K, ? extends V> entries) {
        entries.forEach(this::put);
    }

    @Override
    public V putIfAbsent(K key, V value) {
        return key == null ? null : this.shared.putIfAbsent(key, this.shareValue.apply(value));
    }

    @Override
    public V compute(K key, BiFunction<? super K, ? super V, ? extends V> change) {
        return key == null ? null : this.shared.compute(key, this.sharing(change));
    }

    @Override
    public V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> change) {
        return key == null ? null : this.shared.computeIfPresent(key, this.sharing(change));
    }

    @Override
    public V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> join) {
        return this.compute(key, (same, old) -> old == null ? value : join.apply(old, value));
    }

    private BiFunction<K, V, V> sharing(BiFunction<? super K, ? super V, ? extends V> change) {
        return (key, old) -> {
            V value = change.apply(key, old);
            return value == null || value == old ? value : this.shareValue.apply(value);
        };
    }

    @Override
    public V computeIfAbsent(K key, Function<? super K, ? extends V> make) {
        if (key == null) {
            return this.shareValue.apply(make.apply(null));
        }
        return this.shared.computeIfAbsent(key,
            missing -> this.shareValue.apply(make.apply(missing)));
    }

    @Override
    public V get(Object key) {
        return key == null ? null : this.shared.get(key);
    }

    @Override
    public V getOrDefault(Object key, V missing) {
        return key == null ? missing : this.shared.getOrDefault(key, missing);
    }

    @Override
    public boolean containsKey(Object key) {
        return key != null && this.shared.containsKey(key);
    }

    @Override
    public boolean containsValue(Object value) {
        return value != null && this.shared.containsValue(value);
    }

    @Override
    public void forEach(BiConsumer<? super K, ? super V> action) {
        this.shared.forEach(action);
    }

    @Override
    public V remove(Object key) {
        return key == null ? null : this.shared.remove(key);
    }

    @Override
    public boolean remove(Object key, Object value) {
        return key != null && this.shared.remove(key, value);
    }

    @Override
    public void clear() {
        this.shared.clear();
    }

    @Override
    public int size() {
        return this.shared.size();
    }

    @Override
    public boolean isEmpty() {
        return this.shared.isEmpty();
    }

    @Override
    public Set<K> keySet() {
        return this.shared.keySet();
    }

    @Override
    public Collection<V> values() {
        return this.shared.values();
    }

    @Override
    public Set<Map.Entry<K, V>> entrySet() {
        return this.shared.entrySet();
    }
}
