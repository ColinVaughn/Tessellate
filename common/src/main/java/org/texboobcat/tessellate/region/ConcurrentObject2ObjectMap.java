package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.objects.AbstractObject2ObjectMap;
import it.unimi.dsi.fastutil.objects.AbstractObjectSet;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ObjectSet;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** As {@link ConcurrentInt2ObjectMap}, for keys that are objects. A null key is never present. */
public final class ConcurrentObject2ObjectMap<K, V> extends AbstractObject2ObjectMap<K, V> {

    private final ConcurrentHashMap<K, V> backing = new ConcurrentHashMap<>();

    @Override
    public V get(Object key) {
        V value = key == null ? null : this.backing.get(key);
        return value == null ? this.defRetValue : value;
    }

    @Override
    public boolean containsKey(Object key) {
        return key != null && this.backing.containsKey(key);
    }

    @Override
    public V put(K key, V value) {
        V previous = this.backing.put(key, value);
        return previous == null ? this.defRetValue : previous;
    }

    @Override
    public V remove(Object key) {
        V previous = key == null ? null : this.backing.remove(key);
        return previous == null ? this.defRetValue : previous;
    }

    @Override
    public int size() {
        return this.backing.size();
    }

    @Override
    public void clear() {
        this.backing.clear();
    }

    @Override
    public ObjectSet<Object2ObjectMap.Entry<K, V>> object2ObjectEntrySet() {
        return new AbstractObjectSet<>() {
            @Override
            public ObjectIterator<Object2ObjectMap.Entry<K, V>> iterator() {
                Iterator<Map.Entry<K, V>> entries = backing.entrySet().iterator();
                return new ObjectIterator<>() {
                    @Override
                    public boolean hasNext() {
                        return entries.hasNext();
                    }

                    @Override
                    public Object2ObjectMap.Entry<K, V> next() {
                        Map.Entry<K, V> entry = entries.next();
                        return new BasicEntry<>(entry.getKey(), entry.getValue());
                    }

                    @Override
                    public void remove() {
                        entries.remove();
                    }
                };
            }

            @Override
            public int size() {
                return backing.size();
            }
        };
    }
}
