package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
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
        int seen = 0;
        for (int value : map.values()) {
            map.remove(value + 1);
            map.put(value + 1000, value);
            seen++;
            if (seen > 5000) {
                break;
            }
        }
        assertTrue(seen > 0);
    }
}
