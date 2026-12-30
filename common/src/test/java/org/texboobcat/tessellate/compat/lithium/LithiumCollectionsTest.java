package org.texboobcat.tessellate.compat.lithium;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class LithiumCollectionsTest {

    private static final int THREADS = 6;
    private static final int CHUNKS = 300;

    private interface Work {
        void run(int thread) throws Exception;
    }

    // Unlocked, the threads end up searching a full table forever.
    @Test
    @Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void regionsInternTheirTrackersTogether() throws Exception {
        LockedHashSet<String> interned = new LockedHashSet<>();
        inParallel(thread -> {
            for (int i = 0; i < 200_000; i++) {
                String tracker = thread + ":" + i % 500;
                String canonical = interned.addOrGet(tracker);
                assertEquals(tracker, canonical);
                assertSame(canonical, interned.addOrGet(new String(tracker)));
                interned.remove(tracker);
            }
        });
        assertEquals(0, interned.size());
    }

    @Test
    void chunksStayThereWhileOthersLoadAndUnload() throws Exception {
        SharedReadReferenceMap<Object> dispatchers = new SharedReadReferenceMap<>();
        LockedLongSet loaded = new LockedLongSet();
        Object listeners = new Object();
        for (long chunk = 0; chunk < CHUNKS; chunk++) {
            dispatchers.put(chunk, listeners);
            loaded.add(chunk);
        }
        AtomicBoolean done = new AtomicBoolean();
        inParallel(thread -> {
            if (thread == 0) {
                for (long chunk = CHUNKS; chunk < 2_000_000L; chunk++) {
                    dispatchers.put(chunk, listeners);
                    loaded.add(chunk);
                    if (chunk >= 3 * CHUNKS) {
                        dispatchers.remove(chunk - CHUNKS);
                        loaded.remove(chunk - CHUNKS);
                    }
                }
                done.set(true);
                return;
            }
            for (long i = thread; !done.get(); i++) {
                assertSame(listeners, dispatchers.get(i % CHUNKS));
                assertEquals(true, loaded.contains(i % CHUNKS));
            }
        });
        assertNull(dispatchers.get(3 * CHUNKS + 1L));
        assertEquals(dispatchers.size(), loaded.size());
    }

    private static void inParallel(Work work) throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(THREADS, task -> {
            Thread thread = new Thread(task);
            thread.setDaemon(true);
            return thread;
        });
        CyclicBarrier start = new CyclicBarrier(THREADS);
        List<Future<?>> running = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            int thread = i;
            running.add(threads.submit(() -> {
                start.await();
                work.run(thread);
                return null;
            }));
        }
        threads.shutdown();
        for (Future<?> one : running) {
            one.get(60L, TimeUnit.SECONDS);
        }
    }
}
