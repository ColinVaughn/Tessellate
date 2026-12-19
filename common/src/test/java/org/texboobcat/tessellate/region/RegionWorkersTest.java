package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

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
