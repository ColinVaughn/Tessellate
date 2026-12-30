package org.texboobcat.tessellate.compat.immersiveengineering;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LockedHashMapTest {

    @Test
    void regionsAddTogether() {
        for (int run = 0; run < 20; run++) {
            HashMap<Integer, Integer> map = new LockedHashMap<>();
            IntStream.range(0, 20_000).parallel().forEach(i -> {
                map.put(i, i % 2 == 0 ? null : i);
                assertTrue(map.containsKey(i));
                assertEquals(i % 2 == 0 ? null : i, map.get(i));
            });
            assertEquals(20_000, map.size());
        }
    }
}
