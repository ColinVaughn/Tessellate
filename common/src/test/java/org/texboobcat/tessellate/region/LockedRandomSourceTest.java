package org.texboobcat.tessellate.region;

import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LockedRandomSourceTest {

    @Test
    void threadsThatShareAGeneratorDrawWhatOneWould() throws InterruptedException {
        int threads = 8;
        int draws = 20_000;
        XoroshiroRandomSource alone = new XoroshiroRandomSource(5L, 7L);
        Set<Long> expected = new HashSet<>();
        for (int i = 0; i < threads * draws; i++) {
            expected.add(alone.nextLong());
        }

        XoroshiroRandomSource shared = new XoroshiroRandomSource(5L, 7L);
        Set<Long> drawn = ConcurrentHashMap.newKeySet();
        CountDownLatch start = new CountDownLatch(1);
        Thread[] pool = new Thread[threads];
        for (int i = 0; i < threads; i++) {
            pool[i] = new Thread(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    return;
                }
                LockedRandomSource random = new LockedRandomSource(shared);
                for (int n = 0; n < draws; n++) {
                    drawn.add(random.nextLong());
                }
            });
            pool[i].start();
        }
        start.countDown();
        for (Thread thread : pool) {
            thread.join();
        }

        assertEquals(expected, drawn);
    }
}
