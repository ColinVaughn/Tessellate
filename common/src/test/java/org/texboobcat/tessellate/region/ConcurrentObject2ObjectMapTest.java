package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConcurrentObject2ObjectMapTest {

    @Test
    void itIsAMap() {
        ConcurrentObject2ObjectMap<String, Integer> map = new ConcurrentObject2ObjectMap<>();
        assertNull(map.put("a", 1));
        assertEquals(1, map.put("a", 2));
        map.put("b", 3);

        assertEquals(2, map.get("a"));
        assertEquals(new HashMap<>(Map.of("a", 2, "b", 3)), map);
        assertEquals(Set.of("a", "b"), map.keySet());
        assertTrue(map.containsKey("b"));
        assertEquals(3, map.remove("b"));
        assertEquals(1, map.size());
        assertTrue(map.keySet().remove("a"));
        assertTrue(map.isEmpty());
    }

    @Test
    void anUnnamedKeyIsAbsent() {
        ConcurrentObject2ObjectMap<String, Integer> map = new ConcurrentObject2ObjectMap<>();
        assertNull(map.get(null));
        assertNull(map.remove(null));
        assertFalse(map.containsKey(null));
    }

    @Test
    void aLoopOutlivesAChange() {
        ConcurrentObject2ObjectMap<Integer, Integer> map = new ConcurrentObject2ObjectMap<>();
        for (int i = 0; i < 100; i++) {
            map.put(i, i);
        }

        Set<Integer> seen = new HashSet<>();
        for (int key : map.keySet()) {
            assertTrue(seen.add(key), key + " came up twice");
            if (key < 100) {
                map.remove(key | 1);
                map.put(key + 1000, key);
            }
        }

        // The even keys were there throughout, so the loop must reach every one.
        for (int key = 0; key < 100; key += 2) {
            assertTrue(seen.contains(key), key + " was skipped");
        }
    }
}
