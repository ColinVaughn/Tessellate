package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;
import org.texboobcat.tessellate.Config;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LevelScansTest {

    private static List<Integer> numbers(int count) {
        return IntStream.range(0, count).boxed().toList();
    }

    @Test
    void thePartsHaveEveryItemOnceAndInOrder() {
        for (int size : new int[] {0, 1, 7, 512, 513, 4096, 10_001}) {
            for (int most : new int[] {1, 3, 14}) {
                List<Integer> all = new ArrayList<>();
                LevelScans.parts(numbers(size), 512, most).forEach(all::addAll);
                assertEquals(numbers(size), all, size + " in at most " + most);
            }
        }
    }

    @Test
    void aSmallListStaysInOnePart() {
        assertEquals(1, LevelScans.parts(numbers(0), 512, 14).size());
        assertEquals(1, LevelScans.parts(numbers(1023), 512, 14).size());
        assertEquals(2, LevelScans.parts(numbers(1024), 512, 14).size());
    }

    @Test
    void thereAreNeverMorePartsThanAllowed() {
        List<List<Integer>> parts = LevelScans.parts(numbers(100_000), 512, 14);
        assertEquals(14, parts.size());
        int smallest = parts.stream().mapToInt(List::size).min().orElseThrow();
        int largest = parts.stream().mapToInt(List::size).max().orElseThrow();
        assertTrue(largest - smallest <= 1, smallest + " to " + largest);
    }

    @Test
    void withoutWorkersThisThreadRunsTheParts() {
        Thread here = Thread.currentThread();
        List<Thread> ran = new ArrayList<>();
        Runnable part = () -> ran.add(Thread.currentThread());

        assertTrue(LevelScans.run(List.of(part, part, part), 1));

        assertEquals(List.of(here, here, here), ran);
    }

    @Test
    void aFailureOnThisThreadIsTheCallers() {
        assertThrows(IllegalStateException.class, () -> LevelScans.run(List.of(() -> {
            throw new IllegalStateException("part");
        }), 1));
    }

    @Test
    void afterAFailureOnAWorkerThisThreadReadsAloneUntilAReset() {
        int workers = Config.workerThreads;
        Config.workerThreads = 2;
        RegionWorkers.start();
        try {
            assertTrue(LevelScans.mostParts() > 1);
            Runnable fine = () -> { };
            Runnable fails = () -> {
                throw new IllegalStateException("part");
            };

            assertFalse(LevelScans.run(List.of(fine, fails, fine), 1));
            assertEquals(1, LevelScans.mostParts());

            assertTrue(LevelScans.resetFallback());
            assertFalse(LevelScans.resetFallback());
            assertTrue(LevelScans.mostParts() > 1);
        } finally {
            LevelScans.reset();
            RegionWorkers.stop();
            Config.workerThreads = workers;
        }
    }
}
