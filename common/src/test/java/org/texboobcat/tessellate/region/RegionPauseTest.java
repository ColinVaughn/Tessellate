package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(30)
class RegionPauseTest {

    private final Object level = new Object();
    private final RegionGate gate = new RegionGate();
    private final CountDownLatch passed = new CountDownLatch(1);

    @BeforeEach
    void startWorkers() {
        RegionWorkers.start();
    }

    @AfterEach
    void endSection() {
        RegionPause.end();
        RegionWorkers.awaitIdle();
        RegionWorkers.stop();
    }

    // A region whose worker gets to the pause.
    private void runRegion() {
        runRegion(() -> RegionPause.await(this.level));
    }

    private void runRegion(Runnable work) {
        assertTrue(this.gate.tryQueue(System.nanoTime() + TimeUnit.MINUTES.toNanos(1)));
        RegionWorkers.submit(() -> {
            assertTrue(this.gate.tryStart());
            RegionWorkers.beginRun(this.gate);
            try {
                work.run();
                this.passed.countDown();
            } finally {
                RegionWorkers.endRun();
                this.gate.release();
            }
        }, failure -> { });
    }

    @Test
    void theMainThreadDoesNotWaitForARegionThatWaitsForIt() throws Exception {
        assertTrue(RegionPause.begin(this.level, key -> false));
        runRegion();

        this.gate.awaitIdle();

        assertTrue(this.gate.isInFlight(), "it has not finished");
        assertFalse(this.passed.await(50, TimeUnit.MILLISECONDS), "the section still runs");
        RegionPause.end();
        assertTrue(this.passed.await(10, TimeUnit.SECONDS));
        this.gate.awaitIdle();
        assertFalse(this.gate.isInFlight(), "after the section it counts as running again");
    }

    @Test
    void onlyASectionAboutTheSameLevelHoldsARegionUp() throws Exception {
        assertTrue(RegionPause.begin(new Object(), key -> false));
        runRegion();
        assertTrue(this.passed.await(10, TimeUnit.SECONDS));
    }

    @Test
    void aClosedLevelHasNoSection() throws Exception {
        assertFalse(RegionPause.begin(this.level, key -> key == this.level));
        runRegion();
        assertTrue(this.passed.await(10, TimeUnit.SECONDS), "the main thread waits for it");
    }

    @Test
    void waitingForAllTasksLeavesTheOnesThatWait() throws Exception {
        assertTrue(RegionPause.begin(this.level, key -> false));
        runRegion();

        RegionWorkers.awaitIdle();

        assertTrue(this.gate.isInFlight());
        assertFalse(this.passed.await(50, TimeUnit.MILLISECONDS), "the section still runs");
    }

    @Test
    void aWorkerGivesItsLockBackWhileItWaits() throws Exception {
        ReentrantLock lock = new ReentrantLock();
        AtomicBoolean heldAfter = new AtomicBoolean();
        assertTrue(RegionPause.begin(this.level, key -> false));
        runRegion(() -> RegionPause.holding(lock, () -> {
            RegionPause.await(this.level);
            heldAfter.set(lock.isHeldByCurrentThread());
        }));
        this.gate.awaitIdle();

        assertTrue(lock.tryLock(10, TimeUnit.SECONDS));
        lock.unlock();
        RegionPause.end();

        assertTrue(this.passed.await(10, TimeUnit.SECONDS));
        assertTrue(heldAfter.get());
        assertFalse(lock.isLocked());
    }

    @Test
    void whatIsInTheBatchComesBeforeTheWait() throws Exception {
        AtomicInteger flushed = new AtomicInteger();
        Runnable hook = flushed::incrementAndGet;
        AtomicInteger ended = new AtomicInteger();
        Runnable atEnd = ended::incrementAndGet;
        RegionWorkers.onFlush(hook);
        RegionWorkers.onTaskEnd(atEnd);
        try {
            assertTrue(RegionPause.begin(this.level, key -> false));
            runRegion();
            this.gate.awaitIdle();
            assertEquals(1, flushed.get());
            assertEquals(0, ended.get(), "the task goes on after the wait");
        } finally {
            RegionWorkers.removeFlushHook(hook);
            RegionWorkers.removeTaskEndHook(atEnd);
        }
    }

    @Test
    void someWaitForTheSectionOfAnotherLevelToo() throws Exception {
        assertFalse(RegionPause.begin(new Object(), key -> true));
        runRegion(() -> RegionPause.awaitAny(this.level));
        this.gate.awaitIdle();
        assertTrue(this.gate.isInFlight());

        RegionPause.end();
        assertFalse(RegionPause.begin(this.level, key -> true));
        assertTrue(this.passed.await(10, TimeUnit.SECONDS), "the main thread waits for it");
    }
}
