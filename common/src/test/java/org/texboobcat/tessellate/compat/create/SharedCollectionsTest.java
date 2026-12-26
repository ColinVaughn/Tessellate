package org.texboobcat.tessellate.compat.create;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectLists;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SharedCollectionsTest {

    private static final int THREADS = 8;

    @Test
    void regionsShareOneMapPerLevel() throws Exception {
        for (int round = 0; round < 200; round++) {
            SharedCollections.WeakByLevel<Object, Map<Object, Object>> maps =
                new SharedCollections.WeakByLevel<>();
            Object level = new Object();
            List<Map<Object, Object>> seen =
                together(thread -> maps.get(level, any -> new HashMap<>()));
            for (Map<Object, Object> map : seen) {
                assertSame(seen.get(0), map);
            }
        }
    }

    @Test
    void networksOfOneLevelSurviveConcurrentChanges() throws Exception {
        Map<Object, Map<Long, Object>> networks = SharedCollections.levelMap();
        Object level = new Object();
        networks.put(level, new HashMap<>());
        together(thread -> {
            for (long i = 0; i < 20_000; i++) {
                long id = i * THREADS + thread;
                networks.computeIfAbsent(level, any -> new HashMap<>()).put(id, id);
                assertEquals(id, networks.get(level).get(id));
                if (i % 2 == 0) {
                    networks.get(level).remove(id);
                }
            }
            return null;
        });
        assertEquals(THREADS * 10_000, networks.get(level).size());
        networks.remove(level);
        assertNull(networks.get(level));
    }

    @Test
    void aBlockWithoutALevelIsNoError() {
        Map<Object, Map<Long, Object>> networks = SharedCollections.levelMap();
        assertSame(networks.computeIfAbsent(null, any -> new HashMap<>()), networks.get(null));
        SharedCollections.WeakByLevel<Object, String> values =
            new SharedCollections.WeakByLevel<>();
        assertEquals("made", values.get(null, any -> "made"));
        assertTrue(values.containsKey(null));
        values.forEach((level, value) -> assertNull(level));
        values.remove(null);
        assertTrue(values.isEmpty());
    }

    @Test
    void aNullValueIsNoValue() {
        Map<String, Object> flows = SharedCollections.shared(new HashMap<>());
        flows.put("pipe", new Object());
        flows.put("pipe", null);
        assertNull(flows.remove("pipe"));
        assertTrue(flows.isEmpty());
    }

    @Test
    void onlyEmptyPlainCollectionsAreReplaced() {
        assertNotSame(HashSet.class,
            SharedCollections.<Set<String>>shared(new HashSet<>()).getClass());
        assertInstanceOf(SharedCollections.SynchronizedWeakMap.class,
            SharedCollections.shared(new WeakHashMap<>()));
        Map<String, String> ordered = new LinkedHashMap<>();
        assertSame(ordered, SharedCollections.shared(ordered));
        Map<String, String> filled = new HashMap<>(Map.of("a", "b"));
        assertSame(filled, SharedCollections.shared(filled));
        assertNull(SharedCollections.<Object>shared((Object) null));
        // This lambda is not one of Create's.
        Function<Object, Map<String, String>> foreign = any -> new HashMap<>();
        assertSame(foreign, SharedCollections.shared(foreign));
    }

    @Test
    void whatIsAddedWhileTheListIsHandledStaysForTheNextTime() {
        List<String> queued = SharedCollections.shared(
            ObjectLists.synchronize(new ObjectArrayList<>()));
        queued.add("a");
        queued.add("b");
        List<String> handled = new ArrayList<>();
        for (String element : queued) {
            handled.add(element);
            queued.add(element + "2");
        }
        queued.clear();
        assertEquals(List.of("a", "b"), handled);
        assertTrue(queued.contains("a2"));
        handled.clear();
        for (String element : queued) {
            handled.add(element);
        }
        assertEquals(List.of("a2", "b2"), handled);
        assertTrue(queued.isEmpty());
    }

    @Test
    void nothingHandedOverIsLost() throws Exception {
        List<Integer> queued = SharedCollections.shared(
            ObjectLists.synchronize(new ObjectArrayList<>()));
        int each = 20_000;
        Set<Integer> handled = new HashSet<>();
        together(thread -> {
            if (thread == 0) {
                while (handled.size() < (THREADS - 1) * each) {
                    for (Integer element : queued) {
                        assertTrue(handled.add(element));
                    }
                    queued.clear();
                }
            } else {
                for (int i = 0; i < each; i++) {
                    queued.add((thread - 1) * each + i);
                }
            }
            return null;
        });
        assertEquals((THREADS - 1) * each, handled.size());
    }

    @Test
    void scratchSpaceIsNotShared() throws Exception {
        Map<String, Integer> drops = SharedCollections.perThreadMap();
        Set<Integer> full = SharedCollections.perThreadSet();
        together(thread -> {
            for (int i = 0; i < 5_000; i++) {
                drops.put(new String("pos"), thread);
                full.add(thread);
                assertEquals(thread, drops.get("pos"));
                assertEquals(1, full.size());
                assertEquals(1, drops.size());
                assertFalse(full.contains(thread + 1));
                drops.clear();
                full.clear();
            }
            return null;
        });
        Map<String, Integer> identity = SharedCollections.perThreadIdentityMap();
        identity.put(new String("pos"), 1);
        assertNull(identity.get("pos"));
    }

    private interface Work<T> {
        T run(int thread) throws Exception;
    }

    private static <T> List<T> together(Work<T> work) throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(THREADS);
        try {
            CyclicBarrier start = new CyclicBarrier(THREADS);
            List<Callable<T>> calls = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                int thread = i;
                calls.add(() -> {
                    start.await();
                    return work.run(thread);
                });
            }
            List<T> results = new ArrayList<>();
            for (Future<T> call : threads.invokeAll(calls)) {
                results.add(call.get());
            }
            return results;
        } finally {
            threads.shutdownNow();
        }
    }
}
