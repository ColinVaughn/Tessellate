package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.texboobcat.tessellate.compat.ae2.EnergyLock;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(30)
class MainThreadCallsTest {

    private final Thread mainThread = Thread.currentThread();
    private final RegionGate gate = new RegionGate();
    private final AtomicReference<Object> got = new AtomicReference<>("nothing yet");
    private final AtomicReference<Throwable> failure = new AtomicReference<>();

    @BeforeEach
    void startWorkers() {
        RegionWorkers.start();
    }

    @AfterEach
    void stopWorkers() {
        MainThreadCalls.stuckNanos = MainThreadCalls.STUCK_NANOS;
        RegionWorkers.awaitIdle();
        RegionWorkers.stop();
    }

    private void run(RegionGate gate, Runnable work) {
        assertTrue(gate.tryQueue(System.nanoTime() + TimeUnit.MINUTES.toNanos(1)));
        RegionWorkers.submit(() -> {
            assertTrue(gate.tryStart());
            RegionWorkers.beginRun(gate);
            try {
                work.run();
            } finally {
                RegionWorkers.endRun();
                gate.release();
            }
        }, this.failure::set);
    }

    private void askInRegion() {
        run(this.gate, () -> this.got.set(MainThreadCalls.ask(Thread::currentThread)));
    }

    private static void waitUntilAsked() throws InterruptedException {
        while (!MainThreadCalls.canServe()) {
            Thread.sleep(1L);
        }
    }

    @Test
    void theMainThreadAnswersWhileItWaitsForTheRegion() {
        askInRegion();
        this.gate.awaitIdle();
        assertSame(this.mainThread, this.got.get());
    }

    @Test
    void soItDoesWhileItWaitsForAllRegions() {
        askInRegion();
        RegionWorkers.awaitIdle();
        assertSame(this.mainThread, this.got.get());
    }

    @Test
    void theRegionStaysBusyUntilTheMainThreadGetsToIt() throws Exception {
        askInRegion();
        waitUntilAsked();
        assertTrue(this.gate.isBusy());
        MainThreadCalls.serve();
        this.gate.awaitIdle();
        assertSame(this.mainThread, this.got.get());
    }

    @Test
    void inTheMiddleOfTheChunkSystemTheRegionIsIdleInstead() throws Exception {
        askInRegion();
        waitUntilAsked();
        boolean held = MainThreadCalls.hold();
        assertTrue(held);
        MainThreadCalls.serve();
        assertEquals("nothing yet", this.got.get());
        this.gate.awaitIdle();
        RegionWorkers.awaitIdle();
        assertTrue(this.gate.isInFlight());
        MainThreadCalls.release(held);
        assertTrue(this.gate.isBusy());
        this.gate.awaitIdle();
        assertSame(this.mainThread, this.got.get());
    }

    @Test
    void aRegionThatAsksWhileTheMainThreadWaitsThereDoesNotHoldItUp() {
        boolean held = MainThreadCalls.hold();
        askInRegion();
        this.gate.awaitIdle();
        assertEquals("nothing yet", this.got.get());
        MainThreadCalls.release(held);
        this.gate.awaitIdle();
        assertSame(this.mainThread, this.got.get());
    }

    @Test
    void onMainThreadHasTheMainThreadRunTheCall() {
        run(this.gate, () -> this.got.set(
            MainThreadCalls.onMainThread(Thread::currentThread)));
        this.gate.awaitIdle();
        assertSame(this.mainThread, this.got.get());
    }

    @Test
    void onMainThreadRunsACallWithoutAResultOnce() {
        AtomicInteger runs = new AtomicInteger();
        run(this.gate, () -> this.got.set(MainThreadCalls.onMainThread(() -> {
            runs.incrementAndGet();
            return null;
        })));
        this.gate.awaitIdle();
        assertNull(this.got.get());
        assertEquals(1, runs.get());
    }

    @Test
    void onMainThreadRunsTheCallItselfWhereItCannotWait() {
        assertSame(this.mainThread, MainThreadCalls.onMainThread(Thread::currentThread));
        RegionWorkers.submit(() -> this.got.set(
            MainThreadCalls.onMainThread(Thread::currentThread)), this.failure::set);
        RegionWorkers.awaitIdle();
        assertTrue(this.got.get() instanceof Thread thread && thread != this.mainThread);
    }

    @Test
    void onMainThreadRunsTheCallOnceIfTheWorkerGivesUpBefore() throws Exception {
        Object lock = new Object();
        CountDownLatch locked = new CountDownLatch(1);
        AtomicInteger runs = new AtomicInteger();
        run(this.gate, () -> {
            synchronized (lock) {
                locked.countDown();
                this.got.set(MainThreadCalls.onMainThread(() -> {
                    runs.incrementAndGet();
                    return Thread.currentThread();
                }));
            }
        });
        locked.await();
        synchronized (lock) {
            assertTrue(this.got.get() instanceof Thread thread && thread != this.mainThread);
        }
        this.gate.awaitIdle();
        assertEquals(1, runs.get());
    }

    // Else both would make the change.
    @Test
    void aWorkerDoesNotGiveUpOnAChangeThatHasBegun() {
        AtomicReference<Thread> worker = new AtomicReference<>();
        List<String> steps = Collections.synchronizedList(new ArrayList<>());
        ReentrantLock lock = new ReentrantLock();
        run(this.gate, () -> {
            worker.set(Thread.currentThread());
            lock.lock();
            try {
                this.got.set(MainThreadCalls.ask(() -> {
                    assertTrue(MainThreadCalls.commit());
                    steps.add("changed");
                    // The worker finds out that its lock is needed.
                    Thread other = new Thread(lock::lock);
                    other.setDaemon(true);
                    other.start();
                    RegionGate stopped = new RegionGate();
                    assertTrue(stopped.tryClaim());
                    Thread release = new Thread(() -> {
                        sleep(400L);
                        stopped.release();
                    });
                    release.start();
                    stopped.awaitIdle();
                    steps.add("done");
                    return "changed";
                }));
                steps.add("went on");
            } finally {
                lock.unlock();
            }
        });
        this.gate.awaitIdle();
        assertEquals(List.of("changed", "done", "went on"), steps);
        assertEquals("changed", this.got.get());
    }

    @Test
    void anAnswerMayTouchRegionsThatWaitForOthers() throws Exception {
        RegionGate other = new RegionGate();
        run(other, () -> MainThreadCalls.ask(() -> "answer"));
        waitUntilAsked();
        run(this.gate, () -> this.got.set(MainThreadCalls.ask(() -> {
            other.awaitIdle();
            this.gate.awaitIdle();
            return "answer";
        })));
        this.gate.awaitIdle();
        other.awaitIdle();
        assertEquals("answer", this.got.get());
    }

    @Test
    void aWorkerGivesItsRegionsLockBackWhileItWaits() {
        ReentrantLock lock = new ReentrantLock();
        run(this.gate, () -> RegionPause.holding(lock, () -> {
            this.got.set(MainThreadCalls.ask(() -> {
                boolean free = lock.tryLock();
                if (free) {
                    lock.unlock();
                }
                return free;
            }));
            assertTrue(lock.isHeldByCurrentThread());
        }));
        this.gate.awaitIdle();
        assertEquals(true, this.got.get());
        RegionWorkers.awaitIdle();
        assertNull(this.failure.get());
    }

    @Test
    void aWorkerGivesUpWhenTheMainThreadNeedsItsLock() throws Exception {
        Object lock = new Object();
        CountDownLatch locked = new CountDownLatch(1);
        run(this.gate, () -> {
            synchronized (lock) {
                locked.countDown();
                this.got.set(MainThreadCalls.ask(() -> "answer"));
            }
        });
        locked.await();
        synchronized (lock) {
            assertNull(this.got.get());
        }
    }

    @Test
    void aWorkerGivesUpWhenTheAnswerNeedsItsLock() {
        Object lock = new Object();
        run(this.gate, () -> {
            synchronized (lock) {
                this.got.set(MainThreadCalls.ask(() -> {
                    synchronized (lock) {
                        return "answer";
                    }
                }));
            }
        });
        this.gate.awaitIdle();
        assertNull(this.got.get());
    }

    @Test
    void aWorkerGivesUpWhenARegionTheMainThreadWaitsForNeedsItsLock() throws Exception {
        Object lock = new Object();
        RegionGate other = new RegionGate();
        run(this.gate, () -> {
            synchronized (lock) {
                run(other, () -> {
                    synchronized (lock) {
                        this.failure.get();
                    }
                });
                this.got.set(MainThreadCalls.ask(() -> {
                    other.awaitIdle();
                    return "answer";
                }));
            }
        });
        this.gate.awaitIdle();
        other.awaitIdle();
        assertNull(this.got.get());
    }

    @Test
    void aLockThatNoOneWaitsForIsNoReasonToGiveUp() throws Exception {
        Object lock = new Object();
        run(this.gate, () -> {
            synchronized (lock) {
                this.got.set(MainThreadCalls.ask(() -> {
                    sleep(300L);
                    return "answer";
                }));
            }
        });
        Thread.sleep(300L);
        this.gate.awaitIdle();
        assertEquals("answer", this.got.get());
    }

    @Test
    void aFailureReachesTheWorkerAndNotTheMainThread() {
        run(this.gate, () -> MainThreadCalls.ask(() -> {
            throw new IllegalArgumentException("broken");
        }));
        RegionWorkers.awaitIdle();
        assertEquals("broken", this.failure.get().getCause().getMessage());
        assertFalse(MainThreadCalls.isHeld());
    }

    @Test
    void aWorkerDoesNotWaitWhenTheWorkersStop() throws Exception {
        askInRegion();
        waitUntilAsked();
        RegionWorkers.stop();
        assertNull(this.got.get());
        RegionWorkers.start();
    }

    @Test
    void aBatchIsAnsweredOnlyWhileNoneOfItsTasksRuns() {
        AtomicInteger running = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        List<Object> answers = Collections.synchronizedList(new ArrayList<>());
        List<Runnable> tasks = new ArrayList<>();
        for (int i = 0; i < RegionWorkers.poolSize() * 3 + 1; i++) {
            boolean loads = i % 3 != 0;
            tasks.add(() -> {
                for (int part = 0; part < 4; part++) {
                    running.incrementAndGet();
                    sleep(2L);
                    running.decrementAndGet();
                    if (loads) {
                        answers.add(MainThreadCalls.ask(() -> {
                            most.accumulateAndGet(running.get(), Math::max);
                            sleep(1L);
                            most.accumulateAndGet(running.get(), Math::max);
                            return "answer";
                        }));
                    }
                }
            });
        }
        RegionWorkers.runAllAndWait(tasks);
        assertEquals(0, most.get());
        assertEquals(Collections.nCopies(answers.size(), "answer"), answers);
        assertEquals(RegionWorkers.poolSize() * 2 * 4, answers.size());
    }

    @Test
    void aRegionLeftInTheMiddleOfItsTickIsKnownToBe() throws Exception {
        askInRegion();
        waitUntilAsked();
        boolean held = MainThreadCalls.hold();
        this.gate.awaitIdle();
        assertTrue(MainThreadCalls.keepsRegionsWaiting());
        MainThreadCalls.release(held);
        this.gate.awaitIdle();
        held = MainThreadCalls.hold();
        assertFalse(MainThreadCalls.keepsRegionsWaiting());
        MainThreadCalls.release(held);
    }

    // A worker that just begins to wait must not leave the main thread to wait for it for good.
    @Test
    void waitingForAllRegionsWhileOneBeginsToWait() {
        for (int i = 0; i < 2000; i++) {
            boolean held = MainThreadCalls.hold();
            askInRegion();
            RegionWorkers.awaitIdle();
            MainThreadCalls.release(held);
            this.gate.awaitIdle();
            assertSame(this.mainThread, this.got.getAndSet(null));
        }
    }

    @Test
    void aWorkerGivesBackAllLocksItHoldsForTheTick() {
        ReentrantLock outer = new ReentrantLock();
        ReentrantLock inner = new ReentrantLock();
        run(this.gate, () -> RegionPause.holding(outer, () -> RegionPause.holding(inner,
            () -> RegionPause.holding(outer, () -> this.got.set(MainThreadCalls.ask(
                () -> !outer.isLocked() && !inner.isLocked()))))));
        this.gate.awaitIdle();
        assertEquals(true, this.got.get());
        RegionWorkers.awaitIdle();
        assertNull(this.failure.get());
        assertFalse(outer.isLocked() || inner.isLocked());
    }

    @Test
    void aBatchGoesOnWhenOneOfItsTasksNeedsTheLockOfAnother() {
        Object lock = new Object();
        CountDownLatch locked = new CountDownLatch(1);
        // Without the other task, the main thread could answer.
        CountDownLatch begun = new CountDownLatch(1);
        long start = System.nanoTime();
        RegionWorkers.runAllAndWait(List.of(() -> {
            synchronized (lock) {
                locked.countDown();
                awaitLatch(begun);
                this.got.set(MainThreadCalls.ask(() -> "answer"));
            }
        }, () -> {
            begun.countDown();
            awaitLatch(locked);
            synchronized (lock) {
                this.failure.get();
            }
        }));
        assertNull(this.got.get());
        assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(5));
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void aBatchIsAnsweredWhileOthersWaitForTheLockOfTheOneThatAsks() {
        TickLock lock = new TickLock();
        List<Object> answers = Collections.synchronizedList(new ArrayList<>());
        List<Runnable> tasks = new ArrayList<>();
        for (int i = 0; i < RegionWorkers.poolSize() + 2; i++) {
            tasks.add(() -> {
                for (int part = 0; part < 20; part++) {
                    lock.run(() -> answers.add(MainThreadCalls.ask(() -> "answer")));
                }
            });
        }
        RegionWorkers.runAllAndWait(tasks);
        assertEquals(Collections.nCopies(tasks.size() * 20, "answer"), answers);
    }

    // The main thread has to wait for the task that takes long, not for good.
    @Test
    void aBatchIsAnsweredWhenOneTaskTakesLong() {
        TickLock lock = new TickLock();
        List<Object> answers = Collections.synchronizedList(new ArrayList<>());
        Runnable ask = () -> lock.run(() -> answers.add(MainThreadCalls.ask(() -> "answer")));
        RegionWorkers.runAllAndWait(List.of(ask, ask, () -> sleep(500L)));
        assertEquals(List.of("answer", "answer"), answers);
    }

    // Starts two regions, of which the second waits for the lock of the first.
    private RegionGate runBehindALock(Runnable first) throws InterruptedException {
        TickLock lock = new TickLock();
        CountDownLatch locked = new CountDownLatch(1);
        AtomicReference<Thread> second = new AtomicReference<>();
        run(this.gate, () -> lock.run(() -> {
            locked.countDown();
            while (second.get() == null || second.get().getState() != Thread.State.WAITING) {
                sleep(1L);
            }
            first.run();
        }));
        locked.await();
        RegionGate other = new RegionGate();
        run(other, () -> {
            second.set(Thread.currentThread());
            lock.run(() -> { });
        });
        return other;
    }

    @Test
    void anAnswerMayTouchARegionThatWaitsForTheLockOfTheOneThatAsks() throws Exception {
        AtomicReference<RegionGate> other = new AtomicReference<>();
        other.set(runBehindALock(() -> this.got.set(MainThreadCalls.ask(() -> {
            other.get().awaitIdle();
            assertTrue(other.get().isInFlight());
            return "answer";
        }))));
        this.gate.awaitIdle();
        assertEquals("answer", this.got.get());
        other.get().awaitIdle();
        assertFalse(other.get().isInFlight());
    }

    @Test
    void theMainThreadMayTouchItInTheMiddleOfTheChunkSystemToo() throws Exception {
        RegionGate other = runBehindALock(() ->
            this.got.set(MainThreadCalls.ask(Thread::currentThread)));
        waitUntilAsked();
        boolean held = MainThreadCalls.hold();
        other.awaitIdle();
        // Longer than it takes the worker to give up.
        sleep(300L);
        MainThreadCalls.release(held);
        assertTrue(other.isBusy());
        this.gate.awaitIdle();
        assertSame(this.mainThread, this.got.get());
        other.awaitIdle();
    }

    @Test
    void norDoesItWaitForItInASectionThatTheOwnerSitsOut() throws Exception {
        Object level = new Object();
        CountDownLatch passed = new CountDownLatch(1);
        assertTrue(RegionPause.begin(level, key -> false));
        RegionGate other = runBehindALock(() -> {
            RegionPause.await(level);
            passed.countDown();
        });
        other.awaitIdle();
        assertTrue(other.isInFlight());
        assertEquals(1L, passed.getCount());
        RegionPause.end();
        other.awaitIdle();
        assertFalse(other.isInFlight());
        assertEquals(0L, passed.getCount());
    }

    // However long that takes, the main thread gets to the call after it.
    @Test
    void aWorkerWaitsWhileTheMainThreadWaitsForARegionAtWork() throws Exception {
        MainThreadCalls.stuckNanos = TimeUnit.MILLISECONDS.toNanos(200L);
        RegionGate busy = new RegionGate();
        askInRegion();
        waitUntilAsked();
        boolean held = MainThreadCalls.hold();
        run(busy, () -> spin(1000L));
        busy.awaitIdle();
        assertEquals("nothing yet", this.got.get());
        MainThreadCalls.release(held);
        this.gate.awaitIdle();
        assertSame(this.mainThread, this.got.get());
    }

    @Test
    void soItDoesForATaskAtWorkInItsBatch() {
        MainThreadCalls.stuckNanos = TimeUnit.MILLISECONDS.toNanos(200L);
        RegionWorkers.runAllAndWait(List.of(
            () -> this.got.set(MainThreadCalls.ask(() -> "answer")), () -> spin(1000L)));
        assertEquals("answer", this.got.get());
    }

    @Test
    void andForARegionThatWaitsForTheLockOfOneAtWork() throws Exception {
        MainThreadCalls.stuckNanos = TimeUnit.MILLISECONDS.toNanos(200L);
        TickLock lock = new TickLock();
        CountDownLatch locked = new CountDownLatch(1);
        RegionGate busy = new RegionGate();
        RegionGate behind = new RegionGate();
        askInRegion();
        waitUntilAsked();
        boolean held = MainThreadCalls.hold();
        run(busy, () -> lock.run(() -> {
            locked.countDown();
            spin(1500L);
        }));
        locked.await();
        run(behind, () -> lock.run(() -> { }));
        behind.awaitIdle();
        assertEquals("nothing yet", this.got.get());
        MainThreadCalls.release(held);
        this.gate.awaitIdle();
        assertSame(this.mainThread, this.got.get());
        busy.awaitIdle();
    }

    @Test
    void andForABatchThatTheRegionIsNotPartOf() throws Exception {
        MainThreadCalls.stuckNanos = TimeUnit.MILLISECONDS.toNanos(200L);
        askInRegion();
        waitUntilAsked();
        RegionWorkers.runAllAndWait(List.of(() -> spin(1500L), () -> { }));
        assertEquals("nothing yet", this.got.get());
        this.gate.awaitIdle();
        assertSame(this.mainThread, this.got.get());
    }

    @Test
    void shortWaitsBetweenWorkDoNotAddUp() throws Exception {
        MainThreadCalls.stuckNanos = TimeUnit.MILLISECONDS.toNanos(700L);
        askInRegion();
        waitUntilAsked();
        for (int i = 0; i < 4; i++) {
            sleep(300L);
            spin(600L);
        }
        assertEquals("nothing yet", this.got.get());
        this.gate.awaitIdle();
        assertSame(this.mainThread, this.got.get());
    }

    @Test
    void aWorkerGivesUpWhenTheMainThreadIsStuck() throws Exception {
        MainThreadCalls.stuckNanos = TimeUnit.MILLISECONDS.toNanos(200L);
        askInRegion();
        waitUntilAsked();
        boolean held = MainThreadCalls.hold();
        sleep(1000L);
        MainThreadCalls.release(held);
        this.gate.awaitIdle();
        assertNull(this.got.get());
    }

    // It wakes up to look at the region every millisecond, which is no progress.
    @Test
    void norDoesItWaitForARegionThatWaitsForIt() throws Exception {
        MainThreadCalls.stuckNanos = TimeUnit.MILLISECONDS.toNanos(500L);
        CountDownLatch answered = new CountDownLatch(1);
        RegionGate other = new RegionGate();
        run(this.gate, () -> {
            this.got.set(MainThreadCalls.ask(Thread::currentThread));
            answered.countDown();
        });
        waitUntilAsked();
        boolean held = MainThreadCalls.hold();
        run(other, () -> {
            try {
                answered.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        other.awaitIdle();
        MainThreadCalls.release(held);
        this.gate.awaitIdle();
        assertNull(this.got.get());
    }

    // At work, unlike in sleep().
    private static void spin(long millis) {
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        while (System.nanoTime() < end) {
            Thread.onSpinWait();
        }
    }

    // It may be one that the main thread waits for in a way that is not known here.
    @Test
    void aWorkerGivesUpWhenAnyThreadNeedsItsLockForLong() throws Exception {
        Object lock = new Object();
        CountDownLatch locked = new CountDownLatch(1);
        Thread other = new Thread(() -> {
            synchronized (lock) {
                this.failure.get();
            }
        });
        run(this.gate, () -> {
            synchronized (lock) {
                locked.countDown();
                this.got.set(MainThreadCalls.ask(() -> {
                    try {
                        other.join();
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                    return "answer";
                }));
            }
        });
        locked.await();
        other.start();
        this.gate.awaitIdle();
        assertNull(this.got.get());
    }

    @Test
    void aBatchAnswersACallThatIsMadeWhileItAnswersAnother() {
        MainThreadCalls.stuckNanos = TimeUnit.MILLISECONDS.toNanos(500L);
        ReentrantLock lock = new ReentrantLock();
        AtomicReference<Thread> first = new AtomicReference<>();
        AtomicReference<Thread> second = new AtomicReference<>();
        AtomicReference<Object> gaveUp = new AtomicReference<>("nothing yet");
        CountDownLatch asksAgain = new CountDownLatch(1);
        Thread needsLock = new Thread(() -> {
            lock.lock();
            lock.unlock();
        });
        RegionWorkers.runAllAndWait(List.of(
            () -> {
                first.set(Thread.currentThread());
                awaitAsking(second, false);
                MainThreadCalls.ask(() -> {
                    awaitLatch(asksAgain);
                    awaitAsking(second, true);
                    return true;
                });
            },
            () -> {
                lock.lock();
                try {
                    needsLock.start();
                    second.set(Thread.currentThread());
                    awaitAsking(first, true);
                    gaveUp.set(MainThreadCalls.ask(Thread::currentThread));
                } finally {
                    lock.unlock();
                }
                asksAgain.countDown();
                this.got.set(MainThreadCalls.ask(Thread::currentThread));
            }));
        assertNull(gaveUp.get());
        assertSame(this.mainThread, this.got.get());
    }

    private static void awaitAsking(AtomicReference<Thread> thread, boolean asking) {
        while (thread.get() == null || asking && !MainThreadCalls.isAsking(thread.get())) {
            sleep(1L);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void aChangeIsPutOffWhereTheWorkerCannotWait() {
        AtomicReference<Thread> changed = new AtomicReference<>();
        RegionWorkers.submit(() -> MainThreadCalls.changeOnMainThread(
            () -> changed.set(Thread.currentThread())), this.failure::set);
        RegionWorkers.awaitIdle();
        assertNull(changed.get());
        DeferredMainThreadWork.drain();
        assertSame(this.mainThread, changed.get());
    }

    @Test
    void aWorkerThatCannotWaitTakesTheOtherAnswer() {
        RegionWorkers.submit(() -> this.got.set(
            MainThreadCalls.onMainThread(() -> "main", () -> "other")), this.failure::set);
        RegionWorkers.awaitIdle();
        assertEquals("other", this.got.get());
    }

    // As when an energy storage changes its block, for which the main thread waits for the region.
    @Test
    void energyThatARegionCouldNotMoveInTimeMovesAfterwards() {
        EnergyLock lock = new EnergyLock();
        lock.call(() -> {
            run(this.gate, () -> this.got.set(
                lock.call(Thread::currentThread, () -> null)));
            this.gate.awaitIdle();
            assertEquals("nothing yet", this.got.get());
            return null;
        }, () -> null);
        this.gate.awaitIdle();
        assertNull(this.failure.get());
        assertSame(this.mainThread, this.got.get());
    }

    // As when a storage that fills up tells its network, whose lock the region has.
    @Test
    void aRegionWithAnotherEnergyLockDoesNotWaitForTheMainThread() {
        EnergyLock network = new EnergyLock();
        EnergyLock storage = new EnergyLock();
        storage.call(() -> {
            run(this.gate, () -> network.call(() -> {
                this.got.set(storage.call(() -> network.call(() -> "moved", () -> "deferred"),
                    () -> "not moved"));
                return null;
            }, () -> null));
            this.gate.awaitIdle();
            assertEquals("not moved", this.got.get());
            return null;
        }, () -> null);
        assertNull(this.failure.get());
    }

    // It must not wait for the region either, which waits for it.
    @Test
    void anUndisturbedChangeDoesNothingForWorkers() throws Exception {
        askInRegion();
        waitUntilAsked();
        MainThreadCalls.undisturbed(() -> {
            this.gate.awaitIdle();
            assertEquals("nothing yet", this.got.get());
            return null;
        });
        this.gate.awaitIdle();
        assertSame(this.mainThread, this.got.get());
    }
}
