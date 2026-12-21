package org.texboobcat.tessellate.compat;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Hammers {@link WorkerBatch} with more batching threads than cores, several threads going
 * ahead at random, failing calls and calls made from inside a running batch. A lost wake-up
 * hangs instead of failing, so every wait here is bounded and a stuck thread's stack is printed.
 */
@Timeout(120)
class WorkerBatchStressTest {

    private static final int LOCKS = 4;

    /** A lock that notices two threads inside it at once. */
    private static final class Lock {
        int inside;
    }

    @RepeatedTest(5)
    void everyCallRunsOnceInOrderOnItsOwnThreadUnderItsLock() throws Exception {
        int workers = Math.max(8, Runtime.getRuntime().availableProcessors() * 3);
        int aheadThreads = 3;
        int rounds = 60;
        WorkerBatch batch = new WorkerBatch(() -> Thread.currentThread().getName().startsWith("w-"));
        Lock[] locks = new Lock[LOCKS];
        for (int i = 0; i < LOCKS; i++) {
            locks[i] = new Lock();
        }
        int maxCalls = workers * rounds * 300;
        AtomicIntegerArray ran = new AtomicIntegerArray(maxCalls);
        AtomicInteger nextId = new AtomicInteger();
        AtomicInteger throwing = new AtomicInteger();
        AtomicInteger reported = new AtomicInteger();
        ConcurrentLinkedQueue<String> problems = new ConcurrentLinkedQueue<>();
        AtomicBoolean done = new AtomicBoolean();
        AtomicLong aheadCalls = new AtomicLong();

        List<Thread> threads = new ArrayList<>();
        CountDownLatch go = new CountDownLatch(1);
        for (int w = 0; w < workers; w++) {
            Thread worker = new Thread(() -> {
                await(go);
                Thread self = Thread.currentThread();
                int[] last = {-1};
                ThreadLocalRandom random = ThreadLocalRandom.current();
                for (int round = 0; round < rounds; round++) {
                    int calls = random.nextInt(300);
                    for (int c = 0; c < calls; c++) {
                        Lock lock = locks[random.nextInt(LOCKS)];
                        int id = nextId.getAndIncrement();
                        int kind = random.nextInt(1000);
                        if (kind < 10) {
                            throwing.incrementAndGet();
                        }
                        Runnable call = () -> {
                            check(problems, Thread.currentThread() == self, "ran on another thread");
                            check(problems, Thread.holdsLock(lock), "ran outside its lock");
                            check(problems, ++lock.inside == 1, "two threads inside one lock");
                            check(problems, id > last[0], "out of order: " + id + " after " + last[0]);
                            last[0] = id;
                            ran.incrementAndGet(id);
                            if (kind >= 10 && kind < 20) {
                                // A change made while the batch runs: the caller makes it itself.
                                boolean queued = batch.add(lock, () -> {
                                });
                                check(problems, !queued, "a nested call joined the running batch");
                            }
                            lock.inside--;
                            if (kind < 5) {
                                throw new IllegalStateException("call " + id);
                            }
                            if (kind < 10) {
                                throw new AssertionError("call " + id);
                            }
                        };
                        try {
                            check(problems, batch.add(lock, call), "a batching thread was refused");
                        } catch (Throwable t) {
                            // A full buffer runs inside add() and rethrows there.
                            reported.addAndGet(countFailures(t));
                        }
                    }
                    try {
                        batch.flush();
                    } catch (Throwable t) {
                        reported.addAndGet(countFailures(t));
                    }
                    assertBufferEmpty(batch, problems);
                }
            }, "w-" + w);
            threads.add(worker);
        }
        List<Thread> ahead = new ArrayList<>();
        for (int m = 0; m < aheadThreads; m++) {
            Thread main = new Thread(() -> {
                await(go);
                ThreadLocalRandom random = ThreadLocalRandom.current();
                while (!done.get()) {
                    Lock lock = locks[random.nextInt(LOCKS)];
                    int kind = random.nextInt(100);
                    try {
                        batch.ahead(lock, () -> {
                            check(problems, ++lock.inside == 1, "ahead call shared a lock");
                            lock.inside--;
                            if (kind < 5) {
                                batch.ahead(lock, () -> {
                                    check(problems, ++lock.inside == 1, "nested ahead");
                                    lock.inside--;
                                });
                            }
                            if (kind >= 95) {
                                throw new IllegalStateException("ahead failed");
                            }
                        });
                    } catch (IllegalStateException expected) {
                        // Must still have stopped going ahead; checked at the end.
                    }
                    aheadCalls.incrementAndGet();
                    if (random.nextInt(4) == 0) {
                        Thread.yield();
                    }
                }
            }, "main-" + m);
            ahead.add(main);
        }
        threads.forEach(Thread::start);
        ahead.forEach(Thread::start);
        go.countDown();

        joinOrDump(threads, 60);
        done.set(true);
        joinOrDump(ahead, 10);

        assertTrue(problems.isEmpty(), () -> problems.size() + " problems, e.g. "
            + problems.stream().limit(10).toList());
        int total = nextId.get();
        for (int id = 0; id < total; id++) {
            if (ran.get(id) != 1) {
                fail("call " + id + " ran " + ran.get(id) + " times");
            }
        }
        assertEquals(throwing.get(), reported.get(),
            "every failure is rethrown or attached as suppressed, once");
        assertFalse(batch.someoneAhead());
        assertEquals(0, intField(batch, "acquiring").get());
        assertEquals(0, intField(batch, "handingOff").get());
        assertEquals(0, batch.handedOverCount());
        assertTrue(parked(batch).isEmpty());
        System.out.printf("stress: %d workers, %d calls, %d ahead calls, %d failures%n",
            workers, total, aheadCalls.get(), throwing.get());
    }

    /**
     * A main thread that, holding a lock exclusively or from inside a call going ahead, waits for
     * workers to finish a round, as the physics step and a block change in its collision
     * callbacks wait for regions. Workers must hand over rather than wait for that lock, and
     * every call must still run once, under its lock, in order per worker and lock.
     */
    @RepeatedTest(3)
    void workersHandOverWhileTheMainThreadHoldsALockAndWaitsForThem() throws Exception {
        int workers = Math.max(6, Runtime.getRuntime().availableProcessors() * 2);
        int rounds = 80;
        WorkerBatch batch =
            new WorkerBatch(() -> Thread.currentThread().getName().startsWith("w-"));
        Lock[] locks = new Lock[LOCKS];
        for (int i = 0; i < LOCKS; i++) {
            locks[i] = new Lock();
        }
        // Per lock, the last id each worker ran there; only read and written under the lock.
        int[][] last = new int[LOCKS][workers];
        for (int[] row : last) {
            java.util.Arrays.fill(row, -1);
        }
        AtomicIntegerArray ran = new AtomicIntegerArray(workers * rounds * 200);
        AtomicInteger nextId = new AtomicInteger();
        AtomicInteger roundsDone = new AtomicInteger();
        AtomicInteger postponed = new AtomicInteger();
        AtomicInteger postponedRan = new AtomicInteger();
        AtomicLong waits = new AtomicLong();
        ConcurrentLinkedQueue<String> problems = new ConcurrentLinkedQueue<>();
        AtomicBoolean done = new AtomicBoolean();
        List<Thread> threads = new ArrayList<>();
        CountDownLatch go = new CountDownLatch(1);
        for (int w = 0; w < workers; w++) {
            int worker = w;
            threads.add(new Thread(() -> {
                await(go);
                ThreadLocalRandom random = ThreadLocalRandom.current();
                for (int round = 0; round < rounds; round++) {
                    int calls = 1 + random.nextInt(200);
                    for (int c = 0; c < calls; c++) {
                        int which = random.nextInt(LOCKS);
                        Lock lock = locks[which];
                        int id = nextId.getAndIncrement();
                        batch.add(lock, () -> {
                            check(problems, Thread.holdsLock(lock), "ran outside its lock");
                            check(problems, ++lock.inside == 1, "two threads inside one lock");
                            check(problems, id > last[which][worker],
                                "out of order: " + id + " after " + last[which][worker]);
                            last[which][worker] = id;
                            ran.incrementAndGet(id);
                            lock.inside--;
                        });
                    }
                    batch.flush();
                    roundsDone.incrementAndGet();
                }
            }, "w-" + w));
        }
        Thread main = new Thread(() -> {
            await(go);
            ThreadLocalRandom random = ThreadLocalRandom.current();
            while (!done.get()) {
                Lock lock = locks[random.nextInt(LOCKS)];
                int kind = random.nextInt(3);
                if (kind == 0) {
                    batch.beginExclusive(lock);
                    try {
                        synchronized (lock) {
                            check(problems, ++lock.inside == 1, "exclusive shared its lock");
                            int many = random.nextInt(3);
                            for (int i = 0; i < many; i++) {
                                postponed.incrementAndGet();
                                check(problems, batch.postpone(lock, () -> {
                                    check(problems, Thread.holdsLock(lock), "postponed, unlocked");
                                    postponedRan.incrementAndGet();
                                }), "not postponed");
                            }
                            waitForARound(roundsDone, workers * rounds, problems);
                            waits.incrementAndGet();
                            lock.inside--;
                        }
                    } finally {
                        batch.endExclusive(lock);
                    }
                    check(problems, postponedRan.get() == postponed.get(),
                        "a postponed call did not run at the end of its section");
                } else if (kind == 1) {
                    batch.ahead(lock, () -> {
                        check(problems, ++lock.inside == 1, "ahead shared its lock");
                        boolean notified = batch.beginRegionWait();
                        check(problems, notified, "a region wait while ahead was not noticed");
                        try {
                            waitForARound(roundsDone, workers * rounds, problems);
                            waits.incrementAndGet();
                        } finally {
                            batch.endRegionWait();
                        }
                        lock.inside--;
                    });
                } else {
                    batch.ahead(lock, () -> {
                        check(problems, ++lock.inside == 1, "ahead shared its lock");
                        lock.inside--;
                    });
                }
            }
        }, "main");
        threads.forEach(Thread::start);
        main.start();
        go.countDown();

        joinOrDump(threads, 90);
        done.set(true);
        joinOrDump(List.of(main), 10);

        assertTrue(problems.isEmpty(), () -> problems.size() + " problems, e.g. "
            + problems.stream().limit(10).toList());
        int total = nextId.get();
        for (int id = 0; id < total; id++) {
            if (ran.get(id) != 1) {
                fail("call " + id + " ran " + ran.get(id) + " times");
            }
        }
        assertEquals(postponed.get(), postponedRan.get());
        assertFalse(batch.someoneAhead());
        assertEquals(0, intField(batch, "acquiring").get());
        assertEquals(0, intField(batch, "handingOff").get());
        assertEquals(0, batch.handedOverCount());
        assertTrue(parked(batch).isEmpty());
        System.out.printf("hand-off stress: %d workers, %d calls, %d waits for a round%n",
            workers, total, waits.get());
    }

    // Waits, holding a lock, for some worker to finish a round: fails rather than hangs.
    private static void waitForARound(AtomicInteger roundsDone, int allRounds,
                                      ConcurrentLinkedQueue<String> problems) {
        int start = roundsDone.get();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (roundsDone.get() == start && start < allRounds) {
            if (System.nanoTime() > deadline) {
                check(problems, false, "workers waited for a lock held while waiting for them");
                return;
            }
            Thread.onSpinWait();
        }
    }

    /**
     * A batching thread going ahead while another batch runs would count itself as ahead; if its
     * call then fills its own buffer, it waits for itself forever.
     */
    @Test
    void aBatchingThreadGoingAheadDoesNotWaitForItself() throws Exception {
        WorkerBatch batch = new WorkerBatch(() -> Thread.currentThread().getName().startsWith("w-"));
        Object lock = new Object();
        AtomicBoolean release = new AtomicBoolean();
        CountDownLatch otherRunning = new CountDownLatch(1);
        Thread other = new Thread(() -> {
            batch.add(lock, () -> {
                otherRunning.countDown();
                while (!release.get()) {
                    Thread.onSpinWait();
                }
            });
            batch.flush();
        }, "w-other");
        other.start();
        assertTrue(otherRunning.await(5, TimeUnit.SECONDS));

        int[] ran = {0};
        Thread self = new Thread(() -> batch.ahead(new Object(), () -> {
            for (int i = 0; i < WorkerBatch.CAPACITY; i++) {
                batch.add(new Object(), () -> ran[0]++);
            }
        }), "w-self");
        self.setDaemon(true);
        self.start();
        self.join(5000);
        release.set(true);
        boolean hung = self.isAlive();
        joinOrDump(List.of(other), 10);
        assertFalse(hung, "a batching thread waited for its own call going ahead");
        assertEquals(WorkerBatch.CAPACITY, ran[0]);
    }

    @Test
    void aFullBufferRunsAtExactlyTheCapacity() {
        WorkerBatch batch = new WorkerBatch(() -> true);
        Object lock = new Object();
        int[] ran = {0};
        for (int i = 0; i < WorkerBatch.CAPACITY - 1; i++) {
            batch.add(lock, () -> ran[0]++);
        }
        assertEquals(0, ran[0], "127 queued");
        batch.add(lock, () -> ran[0]++);
        assertEquals(WorkerBatch.CAPACITY, ran[0], "the 128th runs the batch");
        batch.add(lock, () -> ran[0]++);
        assertEquals(WorkerBatch.CAPACITY, ran[0], "the 129th starts a new one");
        batch.flush();
        assertEquals(WorkerBatch.CAPACITY + 1, ran[0]);
        for (int i = 0; i < 2 * WorkerBatch.CAPACITY; i++) {
            batch.add(lock, () -> ran[0]++);
        }
        assertEquals(3 * WorkerBatch.CAPACITY + 1, ran[0], "two more full batches, nothing left");
        batch.flush();
        assertEquals(3 * WorkerBatch.CAPACITY + 1, ran[0]);
    }

    @Test
    void aFailedBatchKeepsNoCallsAlive() {
        WorkerBatch batch = new WorkerBatch(() -> true);
        Object lock = new Object();
        for (int i = 0; i < 50; i++) {
            int index = i;
            batch.add(lock, () -> {
                if (index % 7 == 0) {
                    throw new IllegalStateException("call " + index);
                }
            });
        }
        try {
            batch.flush();
            fail("the first failure is rethrown");
        } catch (IllegalStateException expected) {
            assertEquals(7, expected.getSuppressed().length, "the other seven, attached");
        }
        ConcurrentLinkedQueue<String> problems = new ConcurrentLinkedQueue<>();
        assertBufferEmpty(batch, problems);
        assertTrue(problems.isEmpty(), problems::toString);
    }

    /**
     * Back-to-back calls going ahead can hold workers off for as long as they keep coming. Not
     * wrong (the main thread is meant to win), but it bounds how long a main-thread burst stalls
     * every region. Prints how far a worker got while one thread went ahead nonstop.
     */
    @Test
    void workersStillFinishAfterABurstOfCallsGoingAhead() throws Exception {
        WorkerBatch batch = new WorkerBatch(() -> Thread.currentThread().getName().startsWith("w-"));
        Object lock = new Object();
        AtomicBoolean bursting = new AtomicBoolean(true);
        AtomicLong duringBurst = new AtomicLong();
        AtomicLong total = new AtomicLong();
        AtomicBoolean stop = new AtomicBoolean();
        List<Thread> workers = new ArrayList<>();
        for (int w = 0; w < 4; w++) {
            Thread worker = new Thread(() -> {
                while (!stop.get()) {
                    for (int i = 0; i < WorkerBatch.CAPACITY; i++) {
                        batch.add(lock, () -> {
                            total.incrementAndGet();
                            if (bursting.get()) {
                                duringBurst.incrementAndGet();
                            }
                        });
                    }
                }
            }, "w-" + w);
            workers.add(worker);
            worker.start();
        }
        Thread.sleep(100);
        long aheadCalls = 0;
        long burstEnd = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(300);
        long before = duringBurst.get();
        while (System.nanoTime() < burstEnd) {
            batch.ahead(lock, Thread::onSpinWait);
            aheadCalls++;
        }
        long inBurst = duringBurst.get() - before;
        bursting.set(false);
        long afterBurst = total.get();
        Thread.sleep(100);
        stop.set(true);
        joinOrDump(workers, 10);
        assertTrue(total.get() > afterBurst, "workers resume once the burst ends");
        System.out.printf("burst: %d calls ahead in 300 ms; worker calls meanwhile: %d; "
            + "100 ms after: %d%n", aheadCalls, inBurst, total.get() - afterBurst);
    }

    /**
     * {@link java.util.concurrent.locks.LockSupport#park} returns at once on an interrupted
     * thread, so a worker with its interrupt flag set must not wait for a thread going ahead by
     * spinning in its park loop, and must still have the flag afterwards.
     */
    @Test
    void anInterruptedWorkerWaitsWithoutSpinningAndKeepsItsFlag() throws Exception {
        for (boolean interrupted : new boolean[] {false, true}) {
            WorkerBatch batch = new WorkerBatch(() -> Thread.currentThread().getName().equals("w"));
            Object lock = new Object();
            CountDownLatch release = new CountDownLatch(1);
            Thread main = new Thread(() -> batch.ahead(new Object(), () -> await(release)),
                "main");
            AtomicLong cpu = new AtomicLong();
            AtomicBoolean stillInterrupted = new AtomicBoolean();
            CountDownLatch batchRunning = new CountDownLatch(1);
            Thread worker = new Thread(() -> {
                // Two calls: after the first the worker sees the thread ahead and waits.
                batch.add(lock, () -> {
                    batchRunning.countDown();
                    // Not a latch: this thread may be interrupted.
                    while (!batch.someoneAhead()) {
                        Thread.onSpinWait();
                    }
                });
                batch.add(lock, () -> {
                });
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
                long start = cpuNanos();
                batch.flush();
                cpu.set(cpuNanos() - start);
                stillInterrupted.set(Thread.currentThread().isInterrupted());
            }, "w");
            worker.start();
            assertTrue(batchRunning.await(5, TimeUnit.SECONDS));
            main.start();
            Thread.sleep(300);
            release.countDown();
            joinOrDump(List.of(worker, main), 10);
            long cpuMillis = TimeUnit.NANOSECONDS.toMillis(cpu.get());
            System.out.printf("waiting 300 ms for a thread ahead, interrupted=%b: %d ms CPU%n",
                interrupted, cpuMillis);
            assertTrue(cpuMillis < 150, "spun for " + cpuMillis + " ms of a 300 ms wait");
            assertEquals(interrupted, stillInterrupted.get(), "the interrupt flag is kept");
        }
    }

    private static long cpuNanos() {
        return java.lang.management.ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime();
    }

    private static int countFailures(Throwable t) {
        return 1 + t.getSuppressed().length;
    }

    private static void check(ConcurrentLinkedQueue<String> problems, boolean ok, String what) {
        if (!ok && problems.size() < 100) {
            problems.add(Thread.currentThread().getName() + ": " + what);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new AssertionError("latch timed out");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void joinOrDump(List<Thread> threads, long seconds) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        for (Thread thread : threads) {
            thread.join(Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())));
        }
        StringBuilder stuck = new StringBuilder();
        for (Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
            if (threads.contains(entry.getKey()) && entry.getKey().isAlive()) {
                stuck.append(entry.getKey().getName()).append(' ')
                    .append(entry.getKey().getState()).append('\n');
                for (StackTraceElement frame : entry.getValue()) {
                    stuck.append("    at ").append(frame).append('\n');
                }
            }
        }
        if (!stuck.isEmpty()) {
            fail("threads hung:\n" + stuck);
        }
    }

    // Reads this thread's buffer: after a flush it must hold no calls or locks.
    private static void assertBufferEmpty(WorkerBatch batch, ConcurrentLinkedQueue<String> problems) {
        try {
            Field buffers = WorkerBatch.class.getDeclaredField("buffers");
            buffers.setAccessible(true);
            Object buffer = ((ThreadLocal<?>) buffers.get(batch)).get();
            Class<?> type = buffer.getClass();
            Field size = type.getDeclaredField("size");
            Field calls = type.getDeclaredField("calls");
            Field locks = type.getDeclaredField("locks");
            Field running = type.getDeclaredField("running");
            size.setAccessible(true);
            calls.setAccessible(true);
            locks.setAccessible(true);
            running.setAccessible(true);
            check(problems, size.getInt(buffer) == 0, "buffer not empty after flush");
            check(problems, !running.getBoolean(buffer), "buffer still marked running");
            for (Object slot : (Object[]) calls.get(buffer)) {
                check(problems, slot == null, "a flushed call is still referenced");
            }
            for (Object slot : (Object[]) locks.get(buffer)) {
                check(problems, slot == null, "a flushed lock is still referenced");
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static AtomicInteger intField(WorkerBatch batch, String name) {
        try {
            Field field = WorkerBatch.class.getDeclaredField(name);
            field.setAccessible(true);
            return (AtomicInteger) field.get(batch);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Set<Thread> parked(WorkerBatch batch) {
        try {
            Field field = WorkerBatch.class.getDeclaredField("parked");
            field.setAccessible(true);
            return (Set<Thread>) field.get(batch);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
