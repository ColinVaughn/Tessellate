package org.texboobcat.tessellate.compat.sable;

import net.minecraft.world.level.ChunkPos;
import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@link SableHooks} for sub-levels that regions touch, against fakes with Sable's public
 * methods. Public so the hooks' method lookups can see the fakes.
 */
@Timeout(60)
public class SableShipHooksTest {

    public static class FakeShip {
        volatile boolean removed;

        public boolean isRemoved() {
            return this.removed;
        }
    }

    /** {@code LevelPlot}, which refuses a chunk it has. */
    public static class FakePlot {
        final FakeShip ship = new FakeShip();
        final Set<ChunkPos> chunks = new HashSet<>();
        final List<Thread> addedBy = new ArrayList<>();

        public FakeShip getSubLevel() {
            return this.ship;
        }

        public ChunkPos toLocal(ChunkPos global) {
            return new ChunkPos(global.x - 100, global.z - 100);
        }

        public Object getChunkHolder(ChunkPos local) {
            return this.chunks.contains(local) ? this : null;
        }

        public void newEmptyChunk(ChunkPos pos) {
            if (!this.chunks.add(this.toLocal(pos))) {
                throw new IllegalStateException("Chunk already exists at " + pos);
            }
            this.addedBy.add(Thread.currentThread());
        }
    }

    public static class FakeHeatMap {
        private final String failure;

        FakeHeatMap(String failure) {
            this.failure = failure;
        }

        public void tick() {
            throw new RuntimeException(this.failure);
        }
    }

    public static class FakeVectors {
    }

    @AfterEach
    void stopWorkers() {
        RegionWorkers.stop();
    }

    @Test
    void theMainThreadAddsAPlotChunkAtOnce() {
        FakePlot plot = new FakePlot();

        SableHooks.newPlotChunk(plot, new ChunkPos(101, 102));

        assertEquals(Set.of(new ChunkPos(1, 2)), plot.chunks);
    }

    @Test
    void aWorkersPlotChunkIsAddedOnceOnTheMainThread() {
        FakePlot plot = new FakePlot();

        onWorker(() -> {
            SableHooks.newPlotChunk(plot, new ChunkPos(101, 102));
            SableHooks.newPlotChunk(plot, new ChunkPos(101, 102));
            assertTrue(plot.chunks.isEmpty(), "not on the worker");
        });
        DeferredMainThreadWork.drain();

        assertEquals(Set.of(new ChunkPos(1, 2)), plot.chunks);
        assertEquals(List.of(Thread.currentThread()), plot.addedBy);
    }

    @Test
    void aSubLevelThatIsGoneGetsNoPlotChunk() {
        FakePlot plot = new FakePlot();

        onWorker(() -> SableHooks.newPlotChunk(plot, new ChunkPos(101, 102)));
        plot.ship.removed = true;
        DeferredMainThreadWork.drain();

        assertTrue(plot.chunks.isEmpty());
    }

    @Test
    void onlyTheSplitOfARemovedSubLevelMayFail() {
        SableHooks.splitSubLevel(new FakeHeatMap(
            "Sub-level assembly attempted inside plot of already removed sub-level"));

        RuntimeException other = assertThrows(RuntimeException.class,
            () -> SableHooks.splitSubLevel(new FakeHeatMap("Body has been removed")));
        assertEquals("Body has been removed", other.getMessage());
    }

    @Test
    void aSubLevelWithoutABodyIsSavedWithoutVelocity() {
        FakeHandle handle = new FakeHandle();
        assertEquals(new Vector3d(1, 2, 3),
            SableHooks.savedLinearVelocity(handle, new Vector3d()));
        assertEquals(new Vector3d(4, 5, 6),
            SableHooks.savedAngularVelocity(handle, new Vector3d()));

        handle.valid = false;

        assertEquals(new Vector3d(), SableHooks.savedLinearVelocity(handle, new Vector3d()));
        assertEquals(new Vector3d(), SableHooks.savedAngularVelocity(handle, new Vector3d()));
    }

    /** As {@code RigidBodyHandle}. */
    public static final class FakeHandle {
        private boolean valid = true;

        public boolean isValid() {
            return this.valid;
        }

        public Vector3d getLinearVelocity(Vector3d into) {
            return this.read(into.set(1, 2, 3));
        }

        public Vector3d getAngularVelocity(Vector3d into) {
            return this.read(into.set(4, 5, 6));
        }

        private Vector3d read(Vector3d velocity) {
            if (!this.valid) {
                throw new RuntimeException("Body has been removed");
            }
            return velocity;
        }
    }

    @Test
    void onlyANotificationForAMissingSubLevelIsSkipped() {
        FakeShip ship = new FakeShip();
        assertFalse(SableHooks.skipRemoved(null, null, null, null, null, true));
        assertFalse(SableHooks.skipRemoved(null, ship, null, null, null, true));
        ship.removed = true;
        assertTrue(SableHooks.skipRemoved(null, ship, null, null, null, true));
        assertFalse(SableHooks.skipRemoved(null, ship, null, null, null, false),
            "Sable does not notify the pipeline then, so nothing throws");
    }

    @Test
    void aWorkerHasItsOwnBufferAndVectors() {
        double[] shared = new double[7];
        FakeVectors vectors = new FakeVectors();
        AtomicReference<Object> own = new AtomicReference<>();

        assertSame(shared, SableHooks.poseBuffer(shared));
        assertSame(vectors, SableHooks.scratchVectors(vectors));
        Matrix3d matrix = new Matrix3d();
        Vector3d vector = new Vector3d();
        assertSame(matrix, SableHooks.scratchMatrix(matrix));
        assertSame(vector, SableHooks.scratchVector(vector));
        onWorker(() -> {
            assertNotSame(matrix, SableHooks.scratchMatrix(matrix));
            assertNotSame(vector, SableHooks.scratchVector(vector));
            assertSame(SableHooks.scratchVector(vector), SableHooks.scratchVector(vector));
            double[] buffer = SableHooks.poseBuffer(shared);
            assertNotSame(shared, buffer);
            assertEquals(7, buffer.length);
            assertSame(buffer, SableHooks.poseBuffer(shared), "Sable reads back what it wrote");
            own.set(SableHooks.scratchVectors(vectors));
            assertSame(own.get(), SableHooks.scratchVectors(vectors));
        });
        assertNotNull(own.get());
        assertNotSame(vectors, own.get());
    }

    @Test
    void twoWorkersShareNeitherBufferNorVectors() {
        int workers = Config.workerThreads;
        Config.workerThreads = 2;
        try {
            double[] shared = new double[7];
            FakeVectors vectors = new FakeVectors();
            CyclicBarrier both = new CyclicBarrier(2);
            Queue<Object> own = new ConcurrentLinkedQueue<>();
            Runnable task = () -> {
                own.add(SableHooks.poseBuffer(shared));
                own.add(SableHooks.scratchVectors(vectors));
                try {
                    both.await(10L, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new AssertionError("the tasks did not run at once", e);
                }
            };
            onWorkers(task, task);
            Set<Object> distinct = Collections.newSetFromMap(new IdentityHashMap<>());
            distinct.addAll(own);
            assertEquals(4, distinct.size());
        } finally {
            RegionWorkers.stop();
            Config.workerThreads = workers;
        }
    }

    private static void onWorker(Runnable task) {
        onWorkers(task);
    }

    private static void onWorkers(Runnable... tasks) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        RegionWorkers.start();
        for (Runnable task : tasks) {
            RegionWorkers.submit(task, failure::set);
        }
        RegionWorkers.awaitIdle();
        if (failure.get() != null) {
            throw new AssertionError("region task failed", failure.get());
        }
    }
}
