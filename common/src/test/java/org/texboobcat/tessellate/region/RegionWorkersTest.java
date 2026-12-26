package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;
import org.texboobcat.tessellate.Config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RegionWorkersTest {

    @Test
    void awaitIdleCannotPassALiveRegionTask() throws Exception {
        RegionWorkers.TaskTracker tasks = new RegionWorkers.TaskTracker();
        tasks.started();
        CompletableFuture<Void> idle = CompletableFuture.runAsync(tasks::awaitIdle);
        assertThrows(TimeoutException.class, () -> idle.get(50, TimeUnit.MILLISECONDS));

        tasks.finished();
        idle.get(1, TimeUnit.SECONDS);
    }

    @Test
    void urgentTasksRunBeforeThoseAlreadyWaiting() throws Exception {
        Config.reset();
        Config.workerThreads = 1;
        RegionWorkers.start();
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<String> ran = Collections.synchronizedList(new ArrayList<>());
            RegionWorkers.submit(() -> awaitLatch(go), failure -> { });
            RegionWorkers.submit(() -> ran.add("first"), failure -> { });
            RegionWorkers.submit(() -> ran.add("second"), failure -> { });
            RegionWorkers.submitFirst(() -> ran.add("urgent"), failure -> { });
            go.countDown();
            RegionWorkers.awaitIdle();
            assertEquals(List.of("urgent", "first", "second"), ran);
        } finally {
            RegionWorkers.stop();
            Config.reset();
        }
    }

    // The parts of a region's tick each ask whether to stop. If one was told to and the next one is
    // not, what is left of the first would be lost.
    @Test
    void aRunThatHasToStopIsToldSoUntilItEnds() throws Exception {
        Config.reset();
        Config.workerThreads = 2;
        RegionWorkers.start();
        try {
            CountDownLatch otherBusy = new CountDownLatch(1);
            CountDownLatch queued = new CountDownLatch(1);
            CountDownLatch otherEnds = new CountDownLatch(1);
            CountDownLatch thirdRan = new CountDownLatch(1);
            List<Boolean> answers = Collections.synchronizedList(new ArrayList<>());
            RegionWorkers.submit(() -> {
                otherBusy.countDown();
                awaitLatch(otherEnds);
            }, failure -> { });
            awaitLatch(otherBusy);
            RegionWorkers.submit(() -> {
                RegionWorkers.beginRun(new RegionGate());
                awaitLatch(queued);
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
                answers.add(RegionWorkers.shouldStop());
                otherEnds.countDown();
                awaitLatch(thirdRan);
                answers.add(RegionWorkers.shouldStop());
                RegionWorkers.endRun();
                RegionWorkers.beginRun(new RegionGate());
                answers.add(RegionWorkers.shouldStop());
                RegionWorkers.endRun();
            }, failure -> { });
            RegionWorkers.submit(thirdRan::countDown, failure -> { });
            queued.countDown();
            RegionWorkers.awaitIdle();
            assertEquals(List.of(true, true, false), answers);
        } finally {
            RegionWorkers.stop();
            Config.reset();
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void taskEndHooksRunAfterAFailedTaskAndTheirFailuresAreKept() {
        List<String> ran = new ArrayList<>();
        IllegalStateException hookFailure = new IllegalStateException("hook");
        Runnable record = () -> ran.add("hook");
        Runnable fail = () -> {
            throw hookFailure;
        };
        RegionWorkers.onTaskEnd(record);
        RegionWorkers.onTaskEnd(fail);
        try {
            // A hook failure after a task that succeeded is the task's failure.
            assertSame(hookFailure, RegionWorkers.runTask(() -> ran.add("task")));
            assertEquals(List.of("task", "hook"), ran);

            IllegalArgumentException taskFailure = new IllegalArgumentException("task");
            Throwable failure = RegionWorkers.runTask(() -> {
                throw taskFailure;
            });
            assertSame(taskFailure, failure);
            assertSame(hookFailure, failure.getSuppressed()[0]);
            assertEquals(List.of("task", "hook", "hook"), ran);
        } finally {
            RegionWorkers.removeTaskEndHook(record);
            RegionWorkers.removeTaskEndHook(fail);
        }
        assertNull(RegionWorkers.runTask(() -> ran.add("task")), "removed hooks no longer run");
        assertEquals("task", ran.get(ran.size() - 1));
    }

    @Test
    void whatATaskCollectedIsFlushedBeforeItEnds() {
        List<String> ran = new ArrayList<>();
        Runnable end = () -> ran.add("end");
        Runnable flush = () -> ran.add("flush");
        RegionWorkers.onTaskEnd(end);
        RegionWorkers.onFlush(flush);
        try {
            assertNull(RegionWorkers.runTask(() -> {
                RegionWorkers.flushNow();
                ran.add("task");
            }));
            assertEquals(List.of("flush", "task", "flush", "end"), ran);
        } finally {
            RegionWorkers.removeTaskEndHook(end);
            RegionWorkers.removeFlushHook(flush);
        }
    }

    @Test
    void aTaskCanRunItsEndHooksBeforeReleasingWhatOthersWaitFor() {
        // A region task releases its claim inside the task, so hooks must flush before that or the
        // region's next tick can start while the flush still reads its blocks.
        boolean[] released = {false};
        List<Boolean> releasedWhenHookRan = new ArrayList<>();
        IllegalStateException hookFailure = new IllegalStateException("flush");
        Runnable record = () -> {
            releasedWhenHookRan.add(released[0]);
            if (releasedWhenHookRan.size() == 1) {
                throw hookFailure;
            }
        };
        RegionWorkers.onTaskEnd(record);
        try {
            Throwable failure = RegionWorkers.runTask(() -> {
                try {
                    // the region tick
                } finally {
                    RegionWorkers.runTaskEndHooksNow();
                    released[0] = true;
                }
            });
            assertEquals(false, releasedWhenHookRan.get(0));
            assertSame(hookFailure, failure, "a failure in the early run is still reported");
            assertNull(RegionWorkers.runTask(() -> { }), "and only once");
        } finally {
            RegionWorkers.removeTaskEndHook(record);
        }
    }
}
