package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.texboobcat.tessellate.Config;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// How long the main thread waits on a region that overruns its tick. Each test pins every async
// worker (or one) on a latch standing in for a slow region, then times the main-thread operation
// that must not wait for it.
class MainThreadStallTest {

    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void cleanUp() {
        this.release.countDown();
        RegionWorkers.stop();
        DeferredMainThreadWork.reset();
        MainThreadBoundaries.reset();
    }

    private void occupy(int tasks) throws InterruptedException {
        CountDownLatch running = new CountDownLatch(tasks);
        for (int i = 0; i < tasks; i++) {
            RegionWorkers.submit(() -> {
                running.countDown();
                awaitRelease();
            }, failure -> { });
        }
        assertTrue(running.await(2, TimeUnit.SECONDS), "async tasks did not start");
    }

    // Ignores interrupts, like a region stuck in a mod's code that shutdownNow cannot break.
    private void awaitRelease() {
        while (this.release.getCount() > 0) {
            try {
                this.release.await();
            } catch (InterruptedException ignored) {
            }
        }
    }

    private static long millisSince(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    @Test
    void barrierBatchRunsWhileEveryAsyncWorkerIsBusy() throws Exception {
        Config.reset();
        RegionWorkers.start();
        occupy(RegionWorkers.poolSize());

        List<Runnable> batch = new ArrayList<>();
        AtomicBoolean first = new AtomicBoolean();
        AtomicBoolean second = new AtomicBoolean();
        batch.add(() -> first.set(true));
        batch.add(() -> second.set(true));
        long start = System.nanoTime();
        // On a shared FIFO pool this would queue behind the overrunning regions.
        CompletableFuture.runAsync(() -> RegionWorkers.runAllAndWait(batch))
            .get(2, TimeUnit.SECONDS);
        long waited = millisSince(start);

        assertTrue(first.get() && second.get());
        assertTrue(waited < 500, "spawn/barrier batch waited " + waited + " ms for async regions");
        System.out.println("barrier batch with all async workers busy: " + waited + " ms");
    }

    @Test
    void commandReplayDoesNotStallBehindAnOverrunningRegion() throws Exception {
        Config.reset();
        RegionWorkers.start();
        occupy(1);
        AtomicBoolean ran = new AtomicBoolean();
        CommandReplays.defer(() -> ran.set(true));

        long start = System.nanoTime();
        DeferredMainThreadWork.drain();
        long waited = millisSince(start);
        assertFalse(ran.get(), "the replay ran while a region was still in flight");
        assertTrue(waited < 100, "drain waited " + waited + " ms for the overrunning region");
        System.out.println("command replay drain with a region in flight: " + waited + " ms");

        this.release.countDown();
        RegionWorkers.awaitIdle();
        DeferredMainThreadWork.drain();
        assertTrue(ran.get(), "the replay did not run once the region finished");
    }

    @Test
    void globalDeferralStallsButAreaScopedDeferralDoesNot() throws Exception {
        Config.reset();
        RegionWorkers.start();
        occupy(1);

        // Area-scoped, as RedstoneUpdates.defer: an idle target area replays at once.
        AtomicBoolean scoped = new AtomicBoolean();
        DeferredMainThreadWork.deferWhen(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
            () -> true, () -> scoped.set(true));
        long start = System.nanoTime();
        DeferredMainThreadWork.drain();
        long scopedWait = millisSince(start);
        assertTrue(scoped.get());
        assertTrue(scopedWait < 100, "area-scoped drain waited " + scopedWait + " ms");

        // Global: the drain waits for every region to finish.
        AtomicBoolean global = new AtomicBoolean();
        DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
            () -> global.set(true));
        CompletableFuture.delayedExecutor(300, TimeUnit.MILLISECONDS)
            .execute(this.release::countDown);
        start = System.nanoTime();
        DeferredMainThreadWork.drain();
        long globalWait = millisSince(start);
        assertTrue(global.get());
        assertTrue(globalWait >= 250, "global drain only waited " + globalWait + " ms");
        System.out.println("deferred block update drain, region overrunning 300 ms: global "
            + globalWait + " ms, area-scoped " + scopedWait + " ms");
    }

    @Test
    void aGlobalDeferralWaitsForTheRegionThatQueuedIt() throws Exception {
        Config.reset();
        RegionWorkers.start();
        AtomicBoolean ran = new AtomicBoolean();
        CountDownLatch queued = new CountDownLatch(1);
        RegionWorkers.submit(() -> {
            DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.MOD_COMPATIBILITY,
                () -> ran.set(true));
            queued.countDown();
            awaitRelease();
        }, failure -> { });
        assertTrue(queued.await(1, TimeUnit.SECONDS));

        CompletableFuture<Void> drain = CompletableFuture.runAsync(DeferredMainThreadWork::drain);
        assertThrows(TimeoutException.class, () -> drain.get(50, TimeUnit.MILLISECONDS));
        assertFalse(ran.get());
        this.release.countDown();
        drain.get(1, TimeUnit.SECONDS);
        assertTrue(ran.get());
    }

    @Test
    void aBlockUpdateThatWaitsDoesNotHoldBackNewEntities() {
        AtomicBoolean mayUpdate = new AtomicBoolean();
        List<String> ran = new ArrayList<>();
        DeferredMainThreadWork.deferWhen(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
            mayUpdate::get, () -> ran.add("update"));
        DeferredMainThreadWork.defer(() -> ran.add("after it"));
        DeferredMainThreadWork.deferNew(MainThreadBoundaries.Boundary.ENTITY_LIFECYCLE,
            () -> ran.add("entity"));

        DeferredMainThreadWork.drain();
        assertEquals(List.of("entity"), ran);

        mayUpdate.set(true);
        DeferredMainThreadWork.drain();
        assertEquals(List.of("entity", "update", "after it"), ran);
    }

    @Test
    void stuckWorkerDoesNotHoldUpTheNextSession() throws Exception {
        Config.reset();
        RegionWorkers.start();
        occupy(1);
        // Same lifecycle as a server stop whose worker never returns. Its 20 s shutdown timeout is
        // not worth waiting for here, so only the session handover is checked.
        RegionWorkers.stop(0);
        RegionWorkers.start();
        AtomicBoolean ran = new AtomicBoolean();
        RegionWorkers.submit(() -> ran.set(true), failure -> { });

        CompletableFuture.runAsync(RegionWorkers::awaitIdle).get(1, TimeUnit.SECONDS);
        assertTrue(ran.get(), "the next session's task did not run");
        assertFalse(RegionWorkers.anyTaskInFlight(),
            "the previous session's stuck task is still counted");
    }
}
