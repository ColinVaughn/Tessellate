package org.texboobcat.tessellate.compat;

import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SharedObjectOpenHashSetTest {

    @Test
    void itIsASetOfWhatItWasGivenAndWhatWasAdded() {
        ObjectOpenHashSet<String> set = new SharedObjectOpenHashSet<>(List.of("a", "b"));

        assertTrue(set.add("c"));
        assertFalse(set.add("a"));
        assertTrue(set.remove("b"));

        assertEquals(Set.of("a", "c"), set);
        assertEquals(Set.of("a", "c"), set.stream().collect(Collectors.toSet()));
        assertEquals(Set.of("a", "c"), Set.of(set.toArray()));
        assertEquals(2, set.size());
    }

    @Test
    void goingThroughItSeesItAsItWasAndCanRemove() {
        ObjectOpenHashSet<Integer> set = new SharedObjectOpenHashSet<>(List.of(1, 2, 3));

        Set<Integer> seen = new HashSet<>();
        for (ObjectIterator<Integer> each = set.iterator(); each.hasNext();) {
            int element = each.next();
            seen.add(element);
            // Enough to force a rehash.
            for (int more = 10; more < 200; more++) {
                set.add(more * element);
            }
            if (element == 2) {
                each.remove();
            }
        }

        assertEquals(Set.of(1, 2, 3), seen);
        assertFalse(set.contains(2));
        assertTrue(set.contains(1) && set.contains(3) && set.contains(190));
    }

    @Test
    void severalThreadsChangeItWhileOthersGoThroughIt() throws InterruptedException {
        ObjectOpenHashSet<Integer> set = new SharedObjectOpenHashSet<>(List.of());
        List<Throwable> failures = new ArrayList<>();
        List<Thread> threads = new ArrayList<>();
        for (int thread = 0; thread < 4; thread++) {
            int base = thread * 100_000;
            threads.add(new Thread(() -> {
                for (int i = 0; i < 20_000; i++) {
                    set.add(base + i);
                    if (i % 3 == 0) {
                        set.remove(base + i);
                    }
                    if (i % 500 == 0) {
                        set.forEach(element -> { });
                    }
                }
            }));
        }
        threads.forEach(thread -> thread.setUncaughtExceptionHandler((in, failure) -> {
            synchronized (failures) {
                failures.add(failure);
            }
        }));
        threads.forEach(Thread::start);
        for (Thread thread : threads) {
            thread.join();
        }

        assertEquals(List.of(), failures);
        assertEquals(4 * (20_000 - 6_667), set.size());
    }

    private static final class Moving {
        private int hash;

        @Override
        public int hashCode() {
            return this.hash;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Moving moving && moving.hash == this.hash;
        }
    }

    // Like Create Aeronautics' lodestones, whose position is part of the hash.
    @Test
    void anElementWhoseHashChangedCanBeRemovedOnTheWay() {
        ObjectOpenHashSet<Moving> set = new SharedObjectOpenHashSet<>(List.of());
        for (int i = 0; i < 50; i++) {
            Moving element = new Moving();
            element.hash = i;
            set.add(element);
        }
        set.forEach(element -> element.hash = element.hash * 31 + 1_000);

        int left = 50;
        for (ObjectIterator<Moving> each = set.iterator(); each.hasNext();) {
            Moving element = each.next();
            each.remove();
            assertEquals(--left, set.size());
            assertTrue(set.stream().noneMatch(other -> other == element));
        }
    }
}
