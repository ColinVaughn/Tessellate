package org.texboobcat.tessellate.compat.sable;

import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.texboobcat.tessellate.compat.WorkerBatch;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Where {@link SableHooks} sends each call, without a running game: Minecraft arguments are null
 * and Sable's physics system is a fake with the same public {@code handleBlockChange}.
 * Public so the hook's public method lookup can see {@link FakeSystem}.
 */
// Region workers are waited for without a bound; a deadlock would hang rather than fail.
@Timeout(60)
public class SableHooksTest {

    // Matches WorkerBatch.CAPACITY, which is package-private in another package.
    private static final int BATCH = 128;

    /** Stands in for {@code SubLevelPhysicsSystem}, recording each change it is handed. */
    public static class FakeSystem {
        final List<Change> changes = Collections.synchronizedList(new ArrayList<>());
        volatile Runnable onChange5 = () -> {
        };

        public void handleBlockChange(SectionPos sectionPos, LevelChunkSection section, int x,
                                      int y, int z, BlockState oldState, BlockState newState) {
            this.changes.add(new Change(x, y, z, Thread.currentThread(), Thread.holdsLock(this)));
            if (x == -1) {
                throw new IllegalArgumentException("sable failed");
            }
            if (x == 5) {
                this.onChange5.run();
            }
        }
    }

    record Change(int x, int y, int z, Thread thread, boolean locked) {
    }

    @AfterEach
    void stopWorkers() {
        RegionWorkers.stop();
    }

    @Test
    void offAWorkerABlockChangeIsMadeAtOnceUnderTheSystemsMonitor() {
        FakeSystem system = new FakeSystem();

        SableHooks.physicsBlockChange(system, null, null, 1, 2, 3, null, null);

        assertEquals(List.of(new Change(1, 2, 3, Thread.currentThread(), true)), system.changes);
        assertFalse(Thread.holdsLock(system));
    }

    @Test
    void theSystemsOwnExceptionsReachTheCaller() {
        FakeSystem system = new FakeSystem();

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
            () -> SableHooks.physicsBlockChange(system, null, null, -1, 0, 0, null, null));

        assertEquals("sable failed", thrown.getMessage());
        assertFalse(Thread.holdsLock(system), "the monitor is released when the change throws");
    }

    @Test
    void aSystemWithoutHandleBlockChangeIsReported() {
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
            () -> SableHooks.physicsBlockChange(new Object(), null, null, 0, 0, 0, null, null));

        assertTrue(thrown.getMessage().contains("has no handleBlockChange"), thrown.getMessage());
    }

    @Test
    void onlyTheMainThreadWithNoRegionTaskInFlightMayLoadChunks() throws Exception {
        assertTrue(SableHooks.mayLoadChunks(), "the main thread with nothing in flight");

        AtomicReference<Boolean> onWorker = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        RegionWorkers.start();
        RegionWorkers.submit(() -> {
            onWorker.set(SableHooks.mayLoadChunks());
            running.countDown();
            try {
                finish.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, failure::set);
        assertTrue(running.await(10, TimeUnit.SECONDS));
        try {
            // A load can demote a chunk of the region in flight and wait for it while the hook's
            // caller holds a Sable lock that region's worker needs.
            assertFalse(SableHooks.mayLoadChunks(), "the main thread with a region in flight");
        } finally {
            finish.countDown();
        }
        RegionWorkers.awaitIdle();

        assertEquals(null, failure.get());
        assertEquals(Boolean.FALSE, onWorker.get(), "a region worker");
        assertTrue(SableHooks.mayLoadChunks(), "the main thread once the region is done");
    }

    @Test
    void offAWorkerTheReadHooksMakeTheOriginalCall() {
        // A null level shows which call was made: the original, from inside the hook.
        NullPointerException chunk = assertThrows(NullPointerException.class,
            () -> SableHooks.getChunk(null, 1, 2));
        assertTrue(chunk.getMessage().contains("getChunk"), chunk.getMessage());
        assertEquals("getChunk", chunk.getStackTrace()[0].getMethodName());

        NullPointerException state = assertThrows(NullPointerException.class,
            () -> SableHooks.getBlockState(null, null));
        assertTrue(state.getMessage().contains("getBlockState"), state.getMessage());
    }

    @Test
    void onAWorkerChangesWaitForAFullBatchThenRunInOrderUnderTheLock() throws Exception {
        FakeSystem system = new FakeSystem();
        AtomicInteger seenBeforeFull = new AtomicInteger(-1);
        // A change the system makes while the batch runs goes through at once, not behind it.
        system.onChange5 = () -> SableHooks.physicsBlockChange(system, null, null, 1000, 0, 0,
            null, null);

        Thread worker = onWorker(() -> {
            for (int x = 0; x < BATCH - 1; x++) {
                SableHooks.physicsBlockChange(system, null, null, x, 0, 0, null, null);
            }
            seenBeforeFull.set(system.changes.size());
            SableHooks.physicsBlockChange(system, null, null, BATCH - 1, 0, 0, null, null);
        });

        assertEquals(0, seenBeforeFull.get(), "a worker's changes are queued");
        List<Integer> expected = new ArrayList<>(IntStream.range(0, BATCH).boxed().toList());
        expected.add(6, 1000);
        assertEquals(expected, system.changes.stream().map(Change::x).toList());
        assertTrue(system.changes.stream().allMatch(change -> change.thread() == worker),
            "the worker makes its own changes");
        assertTrue(system.changes.stream().allMatch(Change::locked), "under the system's lock");
    }

    @Test
    void aWorkersQueuedChangesRunWhenItsBatchIsFlushed() throws Exception {
        FakeSystem system = new FakeSystem();
        AtomicInteger queued = new AtomicInteger(-1);

        onWorker(() -> {
            for (int x = 0; x < 3; x++) {
                SableHooks.physicsBlockChange(system, null, null, x, 0, 0, null, null);
            }
            queued.set(system.changes.size());
            // What WorkerBatch.install() arranges at the end of every region task.
            flushThisWorker();
        });

        assertEquals(0, queued.get());
        assertEquals(List.of(0, 1, 2), system.changes.stream().map(Change::x).toList());
        assertTrue(system.changes.stream().allMatch(Change::locked));
    }

    @Test
    void onAWorkerReadHooksStillMakeTheOriginalCallForANonServerLevel() throws Exception {
        AtomicReference<Throwable> chunk = new AtomicReference<>();
        AtomicReference<Throwable> state = new AtomicReference<>();

        onWorker(() -> {
            assertTrue(RegionWorkers.isWorkerThread());
            chunk.set(catching(() -> SableHooks.getChunk(null, 0, 0)));
            state.set(catching(() -> SableHooks.getBlockState(null, null)));
        });

        // Only a ServerLevel is read without loading; anything else gets the original call.
        assertSame(NullPointerException.class, chunk.get().getClass());
        assertEquals("getChunk", chunk.get().getStackTrace()[0].getMethodName());
        assertSame(NullPointerException.class, state.get().getClass());
        assertEquals("getBlockState", state.get().getStackTrace()[0].getMethodName());
    }

    // Runs the task as a region task, waits for it, and returns the worker thread it ran on.
    private static Thread onWorker(Runnable task) throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicReference<Thread> thread = new AtomicReference<>();
        RegionWorkers.start();
        RegionWorkers.submit(() -> {
            thread.set(Thread.currentThread());
            task.run();
        }, failure::set);
        RegionWorkers.awaitIdle();
        if (failure.get() != null) {
            throw new AssertionError("region task failed", failure.get());
        }
        assertNotNull(thread.get());
        return thread.get();
    }

    private static void flushThisWorker() {
        try {
            Field instance = WorkerBatch.class.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            Method flush = WorkerBatch.class.getDeclaredMethod("flush");
            flush.setAccessible(true);
            flush.invoke(instance.get(null));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static Throwable catching(Runnable call) {
        try {
            call.run();
            return null;
        } catch (Throwable t) {
            return t;
        }
    }

    @Test
    void theBatchSizeIsStill128() throws ReflectiveOperationException {
        Field capacity = WorkerBatch.class.getDeclaredField("CAPACITY");
        capacity.setAccessible(true);
        assertEquals(BATCH, capacity.getInt(null), "tuned with tools/bench_sable.py");
    }
}
