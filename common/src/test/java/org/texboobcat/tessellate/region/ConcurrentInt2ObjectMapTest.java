package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class ConcurrentInt2ObjectMapTest {

    @Test
    void aMapThatIsWalkedOftenShowsEveryChange() {
        ConcurrentInt2ObjectMap<String> map = new ConcurrentInt2ObjectMap<>(true);
        assertFalse(map.values().iterator().hasNext());
        map.put(1, "a");
        assertEquals(List.of("a"), List.copyOf(map.values()));
        map.put(2, "b");
        assertEquals(Set.of("a", "b"), new HashSet<>(map.values()));
        map.put(2, "c");
        assertEquals(Set.of("a", "c"), new HashSet<>(map.values()));
        map.remove(1);
        assertEquals(List.of("c"), List.copyOf(map.values()));
        map.clear();
        assertEquals(List.of(), List.copyOf(map.values()));
    }

    // A walk that began before a change must not hide it from later walks.
    @Test
    @Timeout(30)
    void aWalkOnAnotherThreadHidesNoChange() throws Exception {
        ConcurrentInt2ObjectMap<Integer> map = new ConcurrentInt2ObjectMap<>(true);
        AtomicBoolean done = new AtomicBoolean();
        AtomicReference<String> failure = new AtomicReference<>();
        Thread walker = new Thread(() -> {
            while (!done.get()) {
                map.values().forEach(value -> { });
            }
        });
        walker.start();
        try {
            for (int i = 0; i < 300_000 && failure.get() == null; i++) {
                Integer added = i;
                map.put(i, added);
                boolean found = false;
                for (Integer value : map.values()) {
                    found |= value == added;
                }
                map.remove(i);
                if (!found || map.values().iterator().hasNext()) {
                    failure.set((found ? "removed " : "added ") + i + " unseen");
                }
            }
        } finally {
            done.set(true);
            walker.join();
        }
        assertNull(failure.get());
    }
}
