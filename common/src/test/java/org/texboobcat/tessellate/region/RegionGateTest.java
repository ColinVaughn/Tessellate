package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.texboobcat.tessellate.Config;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// On its own thread, because a wait that never ends does not react to an interrupt.
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class RegionGateTest {

    @BeforeEach
    void startWorkers() {
        Config.reset();
    }

    @AfterEach
    void stopWorkers() {
        RegionWorkers.stop();
    }

    private static long in(long millis) {
        return System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
    }

    // A region that goes on until it is asked to stop.
    private static void spin(RegionGate gate, CountDownLatch started) {
        RegionWorkers.submit(() -> {
            if (!gate.tryStart()) {
                return;
            }
            RegionWorkers.beginRun(gate);
            started.countDown();
            while (!gate.stopRequested()) {
                Thread.onSpinWait();
            }
            RegionWorkers.endRun();
            gate.release();
        }, failure -> { });
    }

    private static long millisWaitingFor(RegionGate gate) {
        long start = System.nanoTime();
        gate.awaitIdle();
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    @Test
    void aRunningRegionKeepsItsTimeAndThenHasToStop() throws Exception {
        RegionWorkers.start();
        RegionGate gate = new RegionGate();
        CountDownLatch started = new CountDownLatch(1);
        assertTrue(gate.tryQueue(in(100)));
        spin(gate, started);
        started.await();
        long waited = millisWaitingFor(gate);
        assertFalse(gate.isInFlight());
        assertTrue(waited >= 60 && waited < 1000, "waited " + waited + " ms");
    }

    @Test
    void aRegionWhoseTimeIsUpStopsAtOnce() throws Exception {
        RegionWorkers.start();
        RegionGate gate = new RegionGate();
        CountDownLatch started = new CountDownLatch(1);
        gate.tryQueue(System.nanoTime());
        spin(gate, started);
        started.await();
        assertTrue(millisWaitingFor(gate) < 50);
    }

    // It got its stop time in a tick that had no end, such as one of a sprint.
    @Test
    void aRegionFromAnEarlierTickHasHadItsTime() throws Exception {
        RegionWorkers.start();
        RegionGate gate = new RegionGate();
        CountDownLatch started = new CountDownLatch(1);
        gate.tryQueue(in(20_000));
        spin(gate, started);
        started.await();
        RegionGate.CLOCK.beginTick(System.nanoTime(), TimeUnit.MILLISECONDS.toNanos(50));
        assertTrue(millisWaitingFor(gate) < 1000);
    }

    @Test
    void aRegionKnowsTheTickItLastRanIn() {
        RegionGate gate = new RegionGate();
        assertEquals(-1L, gate.lastRunTick(), "never ran");
        RegionGate.CLOCK.beginTick(System.nanoTime(), TimeUnit.MILLISECONDS.toNanos(50));
        long tick = RegionGate.CLOCK.tick();
        gate.tryQueue(in(20));
        assertTrue(gate.tryStart());
        gate.release();
        assertEquals(tick, gate.lastRunTick());

        RegionGate.CLOCK.beginTick(System.nanoTime(), TimeUnit.MILLISECONDS.toNanos(50));
        gate.tryQueue(in(0));
        gate.awaitIdle();
        assertEquals(tick, gate.lastRunTick(), "taken back before it ran");
    }

    @Test
    void aRegionThatFinishesEarlyIsNotWaitedForAnyLonger() throws Exception {
        RegionWorkers.start();
        RegionGate gate = new RegionGate();
        gate.tryQueue(in(5000));
        RegionWorkers.submit(() -> {
            gate.tryStart();
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            gate.release();
        }, failure -> { });
        assertTrue(millisWaitingFor(gate) < 1000);
    }

    @Test
    void aRegionStillInTheQueueIsTakenBackAndNeverRuns() {
        RegionGate gate = new RegionGate();
        assertTrue(gate.tryQueue(in(20)));
        assertTrue(gate.isInFlight());
        gate.awaitIdle();
        assertFalse(gate.isInFlight());
        assertFalse(gate.tryStart(), "started after it was taken back");
        assertTrue(gate.tryQueue(in(20)), "cannot be queued again");
        assertTrue(gate.tryStart());
        assertFalse(gate.stopRequested(), "kept the stop request of its last run");
    }

    @Test
    void onlyAnIdleRegionCanBeQueued() {
        RegionGate gate = new RegionGate();
        assertTrue(gate.tryClaim());
        assertFalse(gate.tryQueue(0L));
        gate.release();
        assertTrue(gate.tryQueue(0L));
        assertFalse(gate.tryQueue(0L));
        assertFalse(gate.tryClaim());
    }

    @Test
    void aRegionGoingToTheBackOfTheQueueStaysInFlight() {
        RegionGate gate = new RegionGate();
        gate.tryQueue(in(10_000));
        gate.tryStart();
        assertTrue(gate.tryRequeue());
        assertTrue(gate.isInFlight());
        assertTrue(gate.tryStart());
        gate.requestStop();
        assertFalse(gate.tryRequeue(), "queued again although it was asked to stop");
        gate.release();
    }

    // The main thread needs each of them in turn; stopping one after the other would add up.
    @Test
    void regionsTheMainThreadKeepsNeedingStopTogether() throws Exception {
        Config.workerThreads = 4;
        RegionWorkers.start();
        List<RegionGate> gates = new ArrayList<>();
        CountDownLatch started = new CountDownLatch(4);
        long stopAt = in(50);
        for (int i = 0; i < 4; i++) {
            RegionGate gate = new RegionGate();
            gate.awaitIdle();
            gate.tryQueue(stopAt);
            spin(gate, started);
            gates.add(gate);
        }
        RegionGate unneeded = new RegionGate();
        assertTrue(started.await(5, TimeUnit.SECONDS));
        unneeded.tryQueue(stopAt);
        unneeded.tryStart();
        try {
            gates.get(0).awaitIdle();
            for (RegionGate gate : gates) {
                assertTrue(gate.stopRequested() || !gate.isInFlight(), "still running freely");
            }
            assertFalse(unneeded.stopRequested(), "stopped a region nobody waits for");
            gates.forEach(RegionGate::awaitIdle);
        } finally {
            unneeded.release();
        }
    }

    @Test
    void aRegionStuckInTheLastSessionDoesNotHoldUpTheNext() throws Exception {
        RegionWorkers.start();
        RegionGate stuck = new RegionGate();
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        stuck.tryQueue(in(0));
        RegionWorkers.submit(() -> {
            stuck.tryStart();
            started.countDown();
            while (release.getCount() > 0) {
                Thread.onSpinWait();
            }
        }, failure -> { });
        started.await();
        try {
            RegionWorkers.stop(0);
            RegionWorkers.start();
            CountDownLatch later = new CountDownLatch(1);
            RegionWorkers.submit(later::countDown, failure -> { });
            java.util.concurrent.CompletableFuture.runAsync(RegionWorkers::awaitIdle)
                .get(5, TimeUnit.SECONDS);
        } finally {
            release.countDown();
        }
    }

    @Test
    void waitingForEveryRegionStopsThemAll() throws Exception {
        RegionWorkers.start();
        List<RegionGate> gates = new ArrayList<>();
        int count = Math.min(3, RegionWorkers.poolSize());
        CountDownLatch started = new CountDownLatch(count);
        for (int i = 0; i < count; i++) {
            RegionGate gate = new RegionGate();
            gate.tryQueue(in(30));
            spin(gate, started);
            gates.add(gate);
        }
        assertTrue(started.await(5, TimeUnit.SECONDS));
        long start = System.nanoTime();
        RegionWorkers.awaitIdle();
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 1000);
        gates.forEach(gate -> assertFalse(gate.isInFlight()));
        assertFalse(RegionWorkers.anyTaskInFlight());
    }

    @Test
    void aLongRunLetsWaitingRegionsHaveATurn() throws Exception {
        Config.workerThreads = 1;
        RegionWorkers.start();
        RegionGate gate = new RegionGate();
        gate.tryQueue(in(10_000));
        AtomicBoolean second = new AtomicBoolean();
        CountDownLatch yielded = new CountDownLatch(1);
        RegionWorkers.submit(() -> {
            gate.tryStart();
            RegionWorkers.beginRun(gate);
            while (!RegionWorkers.shouldStop()) {
                Thread.onSpinWait();
            }
            RegionWorkers.endRun();
            assertFalse(gate.stopRequested());
            gate.release();
            yielded.countDown();
        }, failure -> { });
        assertFalse(yielded.await(50, TimeUnit.MILLISECONDS), "stopped although nobody waited");
        RegionWorkers.submit(() -> second.set(true), failure -> { });
        assertTrue(yielded.await(5, TimeUnit.SECONDS), "kept its worker from the next region");
        RegionWorkers.awaitIdle();
        assertTrue(second.get());
    }

    // It would only go ahead of the others again.
    @Test
    void anUrgentRunMakesRoomOnlyForUrgentOnes() throws Exception {
        Config.workerThreads = 1;
        RegionWorkers.start();
        RegionGate gate = new RegionGate();
        gate.awaitIdle();
        gate.tryQueue(in(20_000));
        assertTrue(gate.isUrgent());
        List<Boolean> stops = new ArrayList<>();
        RegionWorkers.submit(() -> {
            gate.tryStart();
            RegionWorkers.beginRun(gate);
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
            stops.add(RegionWorkers.shouldStop());
            RegionWorkers.submitFirst(() -> { }, failure -> { });
            stops.add(RegionWorkers.shouldStop());
            RegionWorkers.endRun();
            gate.release();
        }, failure -> { });
        RegionWorkers.submit(() -> { }, failure -> { });
        gate.awaitIdle();
        assertEquals(List.of(false, true), stops);
    }

    // Two threads never hold the region at once, and the owner never works on it while a worker
    // does, however the hand-overs interleave.
    @Test
    void theRegionIsNeverSharedUnderLoad() {
        Config.workerThreads = 3;
        RegionWorkers.start();
        RegionGate gate = new RegionGate();
        AtomicInteger inside = new AtomicInteger();
        AtomicInteger clashes = new AtomicInteger();
        AtomicInteger runs = new AtomicInteger();
        long end = in(1500);
        while (System.nanoTime() < end) {
            long time = ThreadLocalRandom.current().nextLong(60_000);
            assertTrue(gate.tryQueue(System.nanoTime() + time));
            submitUntilDone(gate, inside, clashes, runs);
            gate.awaitIdle();
            if (inside.incrementAndGet() != 1) {
                clashes.incrementAndGet();
            }
            inside.decrementAndGet();
        }
        RegionWorkers.awaitIdle();
        assertEquals(0, clashes.get());
        assertTrue(runs.get() > 1000, "only " + runs.get() + " runs");
    }

    private static void submitUntilDone(RegionGate gate, AtomicInteger inside,
                                        AtomicInteger clashes, AtomicInteger runs) {
        RegionWorkers.submit(() -> {
            if (!gate.tryStart()) {
                return;
            }
            RegionWorkers.beginRun(gate);
            if (inside.incrementAndGet() != 1) {
                clashes.incrementAndGet();
            }
            runs.incrementAndGet();
            long until = System.nanoTime() + ThreadLocalRandom.current().nextLong(40_000);
            while (System.nanoTime() < until && !gate.stopRequested()) {
                Thread.onSpinWait();
            }
            inside.decrementAndGet();
            RegionWorkers.endRun();
            if (ThreadLocalRandom.current().nextBoolean() && gate.tryRequeue()) {
                submitUntilDone(gate, inside, clashes, runs);
            } else {
                gate.release();
            }
        }, failure -> clashes.incrementAndGet());
    }
}
