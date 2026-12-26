package org.texboobcat.tessellate.compat.create;

import com.google.common.collect.MapMaker;
import it.unimi.dsi.fastutil.objects.ObjectLists;

import javax.annotation.Nullable;
import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Queue;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** Stand-ins for collections that Create shares between regions. */
public final class SharedCollections {

    private static final String CREATE = "com.simibubi.create.";

    private SharedCollections() {
    }

    /**
     * What {@code factory} makes for a level, in a form that several regions can use at once. Only
     * for Create's own: another mod's may hold nulls.
     */
    public static <K, V> Function<K, V> shared(Function<K, V> factory) {
        return factory.getClass().getName().startsWith(CREATE)
            ? level -> shared(factory.apply(level))
            : factory;
    }

    @SuppressWarnings("unchecked")
    static <V> V shared(V made) {
        Object shared = made;
        if (made == null || made instanceof Map<?, ?> map && !map.isEmpty()) {
            return made;
        } else if (made.getClass() == WeakHashMap.class) {
            shared = new SynchronizedWeakMap<>();
        } else if (made.getClass() == HashMap.class) {
            shared = concurrentMap();
        } else if (made.getClass() == HashSet.class) {
            shared = concurrentSet();
        } else if (made instanceof ObjectLists.SynchronizedList) {
            shared = new HandoverList<>();
        }
        return (V) shared;
    }

    /** A map that several regions can use at once. */
    public static <K, V> Map<K, V> concurrentMap() {
        return new NullAsAbsent<>();
    }

    /** A map from levels to maps, which it makes such maps of too. */
    public static <V> Map<Object, V> levelMap() {
        return new ByLevel<>();
    }

    /** As {@link #concurrentMap}, for a set. */
    public static <E> Set<E> concurrentSet() {
        return ConcurrentHashMap.newKeySet();
    }

    /**
     * A concurrent map that has nothing for a null key, which Create asks for at times, and in
     * which a null value is no value, as a pipe without connections has.
     */
    static final class NullAsAbsent<K, V> extends ConcurrentHashMap<K, V> {

        @Override
        public V get(Object key) {
            return key == null ? null : super.get(key);
        }

        @Override
        public V getOrDefault(Object key, V otherwise) {
            return key == null ? otherwise : super.getOrDefault(key, otherwise);
        }

        @Override
        public boolean containsKey(Object key) {
            return key != null && super.containsKey(key);
        }

        @Override
        public V remove(Object key) {
            return key == null ? null : super.remove(key);
        }

        @Override
        public V put(K key, V value) {
            return value == null ? this.remove(key) : super.put(key, value);
        }
    }

    /**
     * Takes the place of a {@link WeakHashMap} from levels, and says so by its type. Reading it
     * takes no lock.
     */
    public static final class WeakByLevel<K, V> extends WeakHashMap<K, V> {

        private static final Object NO_LEVEL = new Object();

        // Compares levels by identity, as they compare themselves.
        private final Map<Object, V> values = new MapMaker().weakKeys().makeMap();

        /** What the level has, made with {@code factory} if it has none yet. */
        public V get(K level, Function<K, V> factory) {
            V value = this.get(level);
            if (value != null) {
                return value;
            }
            V made = shared(factory).apply(level);
            if (made == null) {
                return null;
            }
            V first = this.values.putIfAbsent(key(level), made);
            return first != null ? first : made;
        }

        @Override
        public V get(Object level) {
            return this.values.get(key(level));
        }

        @Override
        public V put(K level, V value) {
            return value == null ? this.remove(level) : this.values.put(key(level), value);
        }

        @Override
        public V remove(Object level) {
            return this.values.remove(key(level));
        }

        @Override
        public boolean containsKey(Object level) {
            return this.values.containsKey(key(level));
        }

        @Override
        public int size() {
            return this.values.size();
        }

        @Override
        public boolean isEmpty() {
            return this.values.isEmpty();
        }

        @Override
        public void clear() {
            this.values.clear();
        }

        @Override
        public Collection<V> values() {
            return this.values.values();
        }

        @SuppressWarnings("unchecked")
        @Override
        public void forEach(BiConsumer<? super K, ? super V> action) {
            this.values.forEach((level, value) ->
                action.accept(level == NO_LEVEL ? null : (K) level, value));
        }

        private static Object key(@Nullable Object level) {
            return level == null ? NO_LEVEL : level;
        }
    }

    /** {@link #levelMap}. */
    static final class ByLevel<V> extends ConcurrentHashMap<Object, V> {

        private static final Object NO_LEVEL = new Object();

        @Override
        public V get(Object level) {
            return super.get(key(level));
        }

        @Override
        public V put(Object level, V made) {
            return super.put(key(level), shared(made));
        }

        @Override
        public V computeIfAbsent(Object level, Function<? super Object, ? extends V> factory) {
            return super.computeIfAbsent(key(level), any -> shared(factory.apply(level)));
        }

        @Override
        public V remove(Object level) {
            return super.remove(key(level));
        }

        private static Object key(@Nullable Object level) {
            return level == null ? NO_LEVEL : level;
        }
    }

    /**
     * A list that regions add to and that the main thread goes through and then clears. Going
     * through it takes the elements out, and clearing it does nothing: what a region adds in
     * between stays for the next time.
     */
    static final class HandoverList<E> extends QueueList<E> {

        // Only what is there now: an element's own handling may add it again.
        @Override
        public Iterator<E> iterator() {
            return new Iterator<>() {
                private int left = HandoverList.this.size();

                @Override
                public boolean hasNext() {
                    return this.left > 0 && !HandoverList.this.elements.isEmpty();
                }

                @Override
                public E next() {
                    E next = HandoverList.this.elements.poll();
                    if (next == null) {
                        throw new NoSuchElementException();
                    }
                    this.left--;
                    return next;
                }
            };
        }

        @Override
        public void clear() {
        }
    }

    /** A list to add to and go through, on any thread. It has no positions. */
    public static class QueueList<E> extends AbstractList<E> {

        final Queue<E> elements = new ConcurrentLinkedQueue<>();

        @Override
        public boolean add(E element) {
            return this.elements.add(element);
        }

        @Override
        public Iterator<E> iterator() {
            return this.elements.iterator();
        }

        @Override
        public boolean contains(Object element) {
            return this.elements.contains(element);
        }

        @Override
        public void clear() {
            this.elements.clear();
        }

        @Override
        public E get(int index) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int size() {
            return this.elements.size();
        }
    }

    /** Even a read of a {@link WeakHashMap} changes it. Not for going through. */
    public static final class SynchronizedWeakMap<K, V> extends WeakHashMap<K, V> {

        @Override
        public synchronized V get(Object key) {
            return super.get(key);
        }

        @Override
        public synchronized boolean containsKey(Object key) {
            return super.containsKey(key);
        }

        @Override
        public synchronized V put(K key, V value) {
            return super.put(key, value);
        }

        @Override
        public synchronized V remove(Object key) {
            return super.remove(key);
        }

        @Override
        public synchronized int size() {
            return super.size();
        }

        @Override
        public synchronized void clear() {
            super.clear();
        }
    }

    /** A map that a method uses only while it runs: each thread has its own. */
    public static <K, V> Map<K, V> perThreadMap() {
        return new PerThreadMap<>(HashMap::new);
    }

    /** As {@link #perThreadMap}, comparing keys by identity. */
    public static <K, V> Map<K, V> perThreadIdentityMap() {
        return new PerThreadMap<>(IdentityHashMap::new);
    }

    /** As {@link #perThreadMap}, for a set. */
    public static <E> Set<E> perThreadSet() {
        return new PerThreadSet<>();
    }

    private static final class PerThreadMap<K, V> extends AbstractMap<K, V> {

        private final ThreadLocal<Map<K, V>> own;

        PerThreadMap(Supplier<Map<K, V>> maker) {
            this.own = ThreadLocal.withInitial(maker);
        }

        @Override
        public V get(Object key) {
            return this.own.get().get(key);
        }

        @Override
        public boolean containsKey(Object key) {
            return this.own.get().containsKey(key);
        }

        @Override
        public V put(K key, V value) {
            return this.own.get().put(key, value);
        }

        @Override
        public V remove(Object key) {
            return this.own.get().remove(key);
        }

        @Override
        public void clear() {
            this.own.get().clear();
        }

        @Override
        public Set<Entry<K, V>> entrySet() {
            return this.own.get().entrySet();
        }
    }

    private static final class PerThreadSet<E> extends AbstractSet<E> {

        private final ThreadLocal<Set<E>> own = ThreadLocal.withInitial(HashSet::new);

        @Override
        public boolean add(E element) {
            return this.own.get().add(element);
        }

        @Override
        public boolean contains(Object element) {
            return this.own.get().contains(element);
        }

        @Override
        public Iterator<E> iterator() {
            return this.own.get().iterator();
        }

        @Override
        public int size() {
            return this.own.get().size();
        }

        @Override
        public void clear() {
            this.own.get().clear();
        }
    }
}
