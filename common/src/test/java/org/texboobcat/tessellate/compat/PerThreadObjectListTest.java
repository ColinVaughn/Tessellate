package org.texboobcat.tessellate.compat;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PerThreadObjectListTest {

    @Test
    void itIsAList() {
        List<String> list = new PerThreadObjectList<>();

        list.add("a");
        list.add("c");
        list.add(1, "b");
        list.remove("a");

        assertEquals(List.of("b", "c"), list);
        list.clear();
        assertTrue(list.isEmpty());
    }

    @Test
    void eachThreadFillsItsOwn() throws InterruptedException {
        List<String> list = new PerThreadObjectList<>();
        list.add("mine");
        List<String> other = new ArrayList<>();

        Thread thread = new Thread(() -> {
            other.addAll(list);
            list.add("theirs");
            other.addAll(list);
        });
        thread.start();
        thread.join();

        assertEquals(List.of("theirs"), other);
        assertEquals(List.of("mine"), list);
    }
}
