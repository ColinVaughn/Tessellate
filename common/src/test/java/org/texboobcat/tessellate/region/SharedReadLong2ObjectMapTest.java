package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SharedReadLong2ObjectMapTest {

    @Test
    void behavesLikeAnyOtherMap() {
        Random random = new Random(5);
        Map<Long, Integer> expected = new HashMap<>();
        SharedReadLong2ObjectMap<Integer> map = new SharedReadLong2ObjectMap<>();
        for (int i = 0; i < 200_000; i++) {
            long key = random.nextInt(700) - 350L;
            if (random.nextInt(3) == 0) {
                assertEquals(expected.remove(key), map.remove(key));
            } else {
                assertEquals(expected.put(key, i), map.put(key, (Integer) i));
            }
            assertEquals(expected.size(), map.size());
            long other = random.nextInt(700) - 350L;
            assertEquals(expected.get(other), map.get(other));
            assertEquals(expected.containsKey(other), map.containsKey(other));
        }
        assertEquals(expected, map);
        map.clear();
        assertTrue(map.isEmpty());
        assertNull(map.get(0L));
    }

    @Test
    @Timeout(30)
    void readersFindWhatStaysWhileOthersWrite() {
        SharedReadLong2ObjectMap<Long> map = new SharedReadLong2ObjectMap<>();
        for (long key = 0; key < 500; key++) {
            map.put(key * 31, (Long) (key * 31));
        }
        AtomicBoolean done = new AtomicBoolean();
        List<CompletableFuture<Void>> readers = IntStream.range(0, 4)
            .mapToObj(seed -> CompletableFuture.runAsync(() -> {
                Random random = new Random(seed);
                while (!done.get()) {
                    long stays = random.nextInt(500) * 31L;
                    assertEquals(stays, map.get(stays));
                    long passing = 1_000_000L + random.nextInt(5000);
                    Long seen = map.get(passing);
                    assertTrue(seen == null || seen == passing, "found the value of another key");
                }
            })).toList();
        for (int round = 0; round < 60; round++) {
            for (long key = 1_000_000L; key < 1_005_000L; key++) {
                map.put(key, (Long) key);
            }
            for (long key = 1_000_000L; key < 1_005_000L; key++) {
                map.remove(key);
            }
        }
        done.set(true);
        readers.forEach(CompletableFuture::join);
        assertEquals(500, map.size());
    }
}
