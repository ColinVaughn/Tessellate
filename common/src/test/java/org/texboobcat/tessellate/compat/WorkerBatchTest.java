package org.texboobcat.tessellate.compat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// A lost wake-up or a lock-order bug would hang rather than fail.
@Timeout(30)
class WorkerBatchTest {

    @Test
    void offAWorkerTheCallerMakesTheCallItself() {
        WorkerBatch batch = new WorkerBatch(() -> false);
        assertFalse(batch.add(new Object(), () -> {
            throw new AssertionError("must not be queued");
        }));
    }

    @Test
    void queuedCallsRunInOrderUnderTheirLockWhenFlushed() {
        WorkerBatch batch = new WorkerBatch(() -> true);
        Object first = new Object();
        Object second = new Object();
        List<String> ran = new ArrayList<>();

        assertTrue(batch.add(first, () -> ran.add("a" + Thread.holdsLock(first))));
        assertTrue(batch.add(first, () -> ran.add("b" + Thread.holdsLock(first))));
        assertTrue(batch.add(second, () -> ran.add("c" + Thread.holdsLock(second)
            + Thread.holdsLock(first))));
        assertTrue(ran.isEmpty(), "nothing runs before the flush");

        batch.flush();

        assertEquals(List.of("atrue", "btrue", "ctruefalse"), ran);
        batch.flush();
        assertEquals(3, ran.size(), "a flush runs each call once");
    }

    @Test
    void anErrorInOneCallDoesNotDropTheRest() {
        WorkerBatch batch = new WorkerBatch(() -> true);
        Object lock = new Object();
        int[] ran = {0};
        AssertionError error = new AssertionError("sable assert");
        batch.add(lock, () -> {
            throw error;
        });
        batch.add(lock, () -> ran[0]++);

        assertSame(error, assertThrows(AssertionError.class, batch::flush));
        assertEquals(1, ran[0], "each queued call stands for a change that already happened");
    }

    @Test
    void theSameExceptionThrownTwiceIsRethrownOnce() {
        // HotSpot can throw one preallocated instance for repeated implicit exceptions.
        WorkerBatch batch = new WorkerBatch(() -> true);
        Object lock = new Object();
        int[] ran = {0};
        RuntimeException same = new RuntimeException("reused");
        batch.add(lock, () -> {
            throw same;
        });
        batch.add(lock, () -> {
            throw same;
        });
        batch.add(lock, () -> ran[0]++);

        assertSame(same, assertThrows(RuntimeException.class, batch::flush));
        assertEquals(1, ran[0]);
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
    void aCallMadeWhileTheBatchRunsIsNotQueuedBehindIt() {
        WorkerBatch batch = new WorkerBatch(() -> true);
        Object lock = new Object();
        boolean[] queued = {true};
        batch.add(lock, () -> queued[0] = batch.add(lock, () -> {
        }));

        batch.flush();

        assertFalse(queued[0], "the nested call must run directly, not join the running batch");
    }

    @Test
    void aThreadGoingAheadWaitsForOneCallNotTheWholeBatch() throws Exception {
        WorkerBatch batch =
            new WorkerBatch(() -> "worker".equals(Thread.currentThread().getName()));
        Object lock = new Object();
        List<String> ran = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch batchStarted = new CountDownLatch(1);
        Thread worker = new Thread(() -> {
            batch.add(lock, () -> {
                ran.add("w0");
                batchStarted.countDown();
                // Hold the lock until the other thread has asked to go ahead.
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!batch.someoneAhead() && System.nanoTime() < deadline) {
                    Thread.onSpinWait();
                }
            });
            for (int i = 1; i < 10; i++) {
                String name = "w" + i;
                batch.add(lock, () -> ran.add(name));
            }
            batch.flush();
        }, "worker");
        worker.setDaemon(true);
        worker.start();
        assertTrue(batchStarted.await(5, TimeUnit.SECONDS));

        batch.ahead(lock, () -> ran.add("main"));
        worker.join(5000);
        assertFalse(worker.isAlive(), "the worker finished its batch");

        assertEquals(List.of("w0", "main", "w1", "w2", "w3", "w4", "w5", "w6", "w7", "w8", "w9"),
            ran);
        assertFalse(batch.someoneAhead());
    }

    @Test
    void goingAheadRunsTheCallUnderItsLockAndThenStepsBack() {
        WorkerBatch batch = new WorkerBatch(() -> false);
        Object lock = new Object();
        boolean[] ran = {false};

        batch.ahead(lock, () -> ran[0] = Thread.holdsLock(lock) && batch.someoneAhead());

        assertTrue(ran[0]);
        assertFalse(batch.someoneAhead());
    }

    @Test
    void everyCallRunsEvenIfOneFails() {
        WorkerBatch batch = new WorkerBatch(() -> true);
        Object lock = new Object();
        IllegalStateException first = new IllegalStateException("first");
        int[] ran = {0};
        batch.add(lock, () -> {
            throw first;
        });
        batch.add(lock, () -> ran[0]++);
        batch.add(lock, () -> {
            throw new IllegalArgumentException("second");
        });

        IllegalStateException thrown = assertThrows(IllegalStateException.class, batch::flush);

        assertSame(first, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertEquals(1, ran[0]);
        batch.flush();
        assertEquals(1, ran[0], "a failed batch is not run again");
    }

    @Test
    void aWorkerHandsItsBatchToAThreadHoldingTheLockExclusively() throws Exception {
        // The physics step: the main thread holds the lock and may wait for this worker's region,
        // so the worker must finish its task without the lock.
        WorkerBatch batch =
            new WorkerBatch(() -> "worker".equals(Thread.currentThread().getName()));
        Object lock = new Object();
        List<String> ran = Collections.synchronizedList(new ArrayList<>());
        Thread main = Thread.currentThread();

        batch.beginExclusive(lock);
        synchronized (lock) {
            Thread worker = new Thread(() -> {
                for (int i = 0; i < 3; i++) {
                    String name = "w" + i;
                    batch.add(lock, () -> ran.add(name + (Thread.currentThread() == main)
                        + Thread.holdsLock(lock)));
                }
                batch.flush();
            }, "worker");
            worker.setDaemon(true);
            worker.start();
            worker.join(5000);
            assertFalse(worker.isAlive(), "the worker waited for the lock");
            assertTrue(ran.isEmpty(), "nothing runs inside the exclusive section");
            assertEquals(3, batch.handedOverCount());
        }
        batch.endExclusive(lock);

        assertEquals(List.of("w0truetrue", "w1truetrue", "w2truetrue"), ran);
        assertEquals(0, batch.handedOverCount());
        assertFalse(batch.someoneAhead());
    }

    @Test
    void aHandedOverCallThatFailsIsReportedNotThrownAtTheThreadRunningIt() throws Exception {
        // The thread ending the section is Sable's physics step, which turns anything it throws
        // into a crash; the failure belongs to the worker's region.
        List<Throwable> reported = Collections.synchronizedList(new ArrayList<>());
        WorkerBatch batch = new WorkerBatch(
            () -> "worker".equals(Thread.currentThread().getName()), reported::add);
        Object lock = new Object();
        List<String> ran = Collections.synchronizedList(new ArrayList<>());
        IllegalStateException failure = new IllegalStateException("sable");

        batch.beginExclusive(lock);
        Thread worker = new Thread(() -> {
            batch.add(lock, () -> ran.add("before"));
            batch.add(lock, () -> {
                throw failure;
            });
            batch.add(lock, () -> ran.add("after"));
            batch.flush();
        }, "worker");
        worker.setDaemon(true);
        worker.start();
        worker.join(5000);
        batch.endExclusive(lock);

        assertEquals(List.of("before", "after"), ran);
        assertEquals(List.of(failure), reported);
        assertFalse(batch.someoneAhead());
    }

    @Test
    void aCallMadeInsideTheExclusiveSectionWaitsForItsEnd() {
        WorkerBatch batch = new WorkerBatch(() -> false);
        Object lock = new Object();
        Object other = new Object();
        List<String> ran = new ArrayList<>();

        assertFalse(batch.postpone(lock, () -> ran.add("outside")), "not exclusive");
        batch.beginExclusive(lock);
        assertFalse(batch.postpone(other, () -> ran.add("other")), "another lock");
        assertTrue(batch.postpone(lock, () -> ran.add("a" + Thread.holdsLock(lock))));
        assertTrue(batch.postpone(lock, () -> ran.add("b" + Thread.holdsLock(lock))));
        ran.add("step");
        batch.endExclusive(lock);

        assertEquals(List.of("step", "atrue", "btrue"), ran);
        assertFalse(batch.postpone(lock, () -> ran.add("after")), "no longer exclusive");
    }

    @Test
    void enteringTheSameLockAgainFirstMakesWhatWasPostponedAndHandedOver() throws Exception {
        // Sable's tick holds the lock, and the step inside it enters again: changes made earlier
        // in the tick, by the main thread or handed over by a worker, reach the step.
        WorkerBatch batch =
            new WorkerBatch(() -> "worker".equals(Thread.currentThread().getName()));
        Object lock = new Object();
        List<String> ran = Collections.synchronizedList(new ArrayList<>());

        batch.beginExclusive(lock);
        synchronized (lock) {
            assertTrue(batch.postpone(lock, () -> ran.add("main" + Thread.holdsLock(lock))));
            Thread worker = new Thread(() -> {
                batch.add(lock, () -> ran.add("worker"));
                batch.flush();
            }, "worker");
            worker.setDaemon(true);
            worker.start();
            worker.join(5000);
            assertTrue(ran.isEmpty());

            batch.beginExclusive(lock);
            assertEquals(List.of("maintrue", "worker"), ran);
            assertTrue(batch.postpone(lock, () -> ran.add("in step")));
            batch.endExclusive(lock);
            assertEquals(List.of("maintrue", "worker", "in step"), ran);
            assertTrue(batch.postpone(lock, () -> ran.add("after step")));
        }
        batch.endExclusive(lock);

        assertEquals(List.of("maintrue", "worker", "in step", "after step"), ran);
        assertFalse(batch.someoneAhead());
        assertEquals(0, batch.handedOverCount());
    }

    @Test
    void enteringAnotherLockDoesNotMakeTheFirstLocksCalls() {
        WorkerBatch batch = new WorkerBatch(() -> false);
        Object first = new Object();
        Object second = new Object();
        List<String> ran = new ArrayList<>();

        batch.beginExclusive(first);
        batch.postpone(first, () -> ran.add("first"));
        batch.beginExclusive(second);
        assertTrue(ran.isEmpty());
        batch.endExclusive(second);
        assertTrue(ran.isEmpty(), "the first lock is still held exclusively");
        batch.endExclusive(first);

        assertEquals(List.of("first"), ran);
    }

    @Test
    void aBatchingThreadNeverPostpones() {
        WorkerBatch batch = new WorkerBatch(() -> true);
        Object lock = new Object();
        batch.beginExclusive(lock);
        try {
            assertFalse(batch.postpone(lock, () -> { }));
        } finally {
            batch.endExclusive(lock);
        }
    }

    @Test
    void workersHandOverWhileAThreadAheadWaitsForRegionsAndItRunsThemAfter() throws Exception {
        // A call going ahead that waits for a region (as a block change in a collision callback
        // can). Calls under a lock nobody uses again must still run when it steps back.
        WorkerBatch batch =
            new WorkerBatch(() -> "worker".equals(Thread.currentThread().getName()));
        Object lock = new Object();
        Object quiet = new Object();
        List<String> ran = Collections.synchronizedList(new ArrayList<>());

        batch.ahead(lock, () -> {
            ran.add("main");
            assertTrue(batch.beginRegionWait());
            try {
                Thread worker = new Thread(() -> {
                    batch.add(lock, () -> ran.add("a" + Thread.holdsLock(lock)));
                    batch.add(quiet, () -> ran.add("q" + Thread.holdsLock(quiet)));
                    batch.add(lock, () -> ran.add("b" + Thread.holdsLock(lock)));
                    batch.flush();
                }, "worker");
                worker.setDaemon(true);
                worker.start();
                worker.join(5000);
                assertFalse(worker.isAlive(), "the worker waited for the thread ahead");
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            } finally {
                batch.endRegionWait();
            }
        });

        assertEquals("main", ran.get(0));
        assertEquals(List.of("atrue", "btrue"),
            ran.stream().filter(call -> !call.startsWith("q") && !call.equals("main")).toList());
        assertTrue(ran.contains("qtrue"), "the quiet lock's call ran too: " + ran);
        assertEquals(4, ran.size());
        assertEquals(0, batch.handedOverCount());
        assertFalse(batch.someoneAhead());
    }

    @Test
    void waitingForRegionsOutsideAnAheadCallChangesNothing() {
        WorkerBatch batch = new WorkerBatch(() -> false);
        assertFalse(batch.beginRegionWait(), "nothing held, nothing to release");
    }

    @Test
    void handedOverCallsRunFirstWhenTheWorkerFlushesNext() throws Exception {
        WorkerBatch batch =
            new WorkerBatch(() -> "worker".equals(Thread.currentThread().getName()));
        Object lock = new Object();
        List<String> ran = Collections.synchronizedList(new ArrayList<>());
        // A thread ahead and handing off that then steps back without draining, as if the calls
        // reached the queue after it drained.
        AtomicInteger goingAhead = intField(batch, "goingAhead");
        AtomicInteger handingOff = intField(batch, "handingOff");
        goingAhead.incrementAndGet();
        handingOff.incrementAndGet();
        CountDownLatch handedOver = new CountDownLatch(1);
        CountDownLatch steppedBack = new CountDownLatch(1);
        Thread worker = new Thread(() -> {
            batch.add(lock, () -> ran.add("1"));
            batch.add(lock, () -> ran.add("2"));
            batch.flush();
            handedOver.countDown();
            await(steppedBack);
            batch.add(lock, () -> ran.add("3"));
            batch.flush();
        }, "worker");
        worker.setDaemon(true);
        worker.start();

        assertTrue(handedOver.await(5, TimeUnit.SECONDS));
        assertEquals(2, batch.handedOverCount());
        handingOff.decrementAndGet();
        goingAhead.decrementAndGet();
        steppedBack.countDown();
        worker.join(5000);

        assertEquals(List.of("1", "2", "3"), ran);
        assertEquals(0, batch.handedOverCount());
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

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }
}
