package org.texboobcat.tessellate.compat;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConcurrentListMapTest {

    @Test
    void aListCanChangeWhileItIsGoneThrough() {
        Map<String, List<Integer>> map = new ConcurrentListMap<>();
        map.put("a", new ArrayList<>(List.of(1, 2, 3)));
        List<Integer> list = map.get("a");

        List<Integer> seen = new ArrayList<>();
        for (int element : list) {
            seen.add(element);
            if (element == 1) {
                list.add(4);
                list.removeIf(other -> other == 3);
            }
        }

        // Whether the iterator still sees removed elements is unspecified.
        assertTrue(seen.containsAll(List.of(1, 2, 4)));
        assertEquals(List.of(1, 2, 4), new ArrayList<>(list));
    }

    @Test
    void theFirstListForAKeyStays() {
        Map<String, List<Integer>> map = new ConcurrentListMap<>();

        assertNull(map.putIfAbsent("a", new ArrayList<>(List.of(1))));
        List<Integer> first = map.get("a");
        assertSame(first, map.putIfAbsent("a", new ArrayList<>(List.of(2))));

        assertSame(first, map.get("a"));
        assertTrue(first.contains(1));
    }
}
