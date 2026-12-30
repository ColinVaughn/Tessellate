package org.texboobcat.tessellate.compat;

import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConcurrentObjectSetTest {

    @Test
    void itIsASetOfWhatItWasGivenAndWhatWasAdded() {
        ObjectSet<String> set = new ConcurrentObjectSet<>(List.of("a", "b"));

        assertTrue(set.add("c"));
        assertFalse(set.add("a"));
        assertTrue(set.remove("b"));

        assertEquals(Set.of("a", "c"), set);
        assertEquals(2, set.size());
        assertTrue(set.contains("a"));
        assertFalse(set.contains("b"));
    }

    @Test
    void nullIsNotInItAsInTheSetItStandsInFor() {
        ObjectSet<String> set = new ConcurrentObjectSet<>(List.of("a"));

        assertFalse(set.contains(null));
        assertFalse(set.remove(null));
    }

    @Test
    void itsIteratorTakesElementsOut() {
        ObjectSet<String> set = new ConcurrentObjectSet<>(List.of("a", "b", "c"));

        for (ObjectIterator<String> each = set.iterator(); each.hasNext();) {
            if (!each.next().equals("b")) {
                each.remove();
            }
        }

        assertEquals(new ObjectOpenHashSet<>(List.of("b")), set);
    }

    // An ObjectOpenHashSet fails here: its iterator runs past the end of the table.
    @Test
    void goingThroughItSurvivesChangesFromAnotherThread() throws InterruptedException {
        ObjectSet<Integer> set = new ConcurrentObjectSet<>(List.of());
        AtomicBoolean stop = new AtomicBoolean();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread changer = new Thread(() -> {
            try {
                for (int round = 0; !stop.get(); round++) {
                    for (int i = 0; i < 64; i++) {
                        set.add(i);
                    }
                    for (int i = 0; i < 64; i++) {
                        set.remove(i);
                    }
                    if (round % 16 == 0) {
                        set.clear();
                    }
                }
            } catch (Throwable thrown) {
                failure.set(thrown);
            }
        });
        changer.start();
        try {
            for (int round = 0; round < 20_000; round++) {
                for (Integer element : set) {
                    assertTrue(element >= 0 && element < 64);
                }
            }
        } finally {
            stop.set(true);
            changer.join();
        }

        assertNull(failure.get());
    }

    @Test
    void aPartGoesOnlyThroughWhatItHasAndRemovesFromBoth() {
        ConcurrentObjectSet<String> all = new ConcurrentObjectSet<>(List.of("a", "b", "new"));
        ConcurrentObjectSet<String> part = new ConcurrentObjectSet<>(List.of("a", "b", "gone"));

        List<String> seen = new java.util.ArrayList<>();
        for (ObjectIterator<String> each = part.partOf(all); each.hasNext();) {
            String element = each.next();
            seen.add(element);
            if (element.equals("a")) {
                each.remove();
            }
        }

        assertEquals(java.util.Set.of("a", "b"), java.util.Set.copyOf(seen));
        assertEquals(java.util.Set.of("b", "new"), all);
        assertEquals(java.util.Set.of("b"), part);
    }
}
