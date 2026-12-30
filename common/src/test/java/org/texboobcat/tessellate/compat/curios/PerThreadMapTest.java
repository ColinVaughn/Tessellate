package org.texboobcat.tessellate.compat.curios;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PerThreadMapTest {

    @Test
    void anotherThreadCannotEmptyIt() {
        Map<String, Integer> map = new PerThreadMap<>();
        map.put("mask", 1);

        boolean emptyThere = CompletableFuture.supplyAsync(() -> {
            boolean empty = map.isEmpty();
            map.clear();
            return empty;
        }).join();

        assertTrue(emptyThere);
        assertEquals(1, map.get("mask"));
    }
}
