package org.texboobcat.tessellate.compat.sable;

import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.texboobcat.tessellate.compat.WorkerBatch;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Per-call cost of {@link SableHooks#physicsBlockChange} against calling the physics system
 * directly. Not a unit test: run with {@code TESSELLATE_BENCH=1}.
 */
@EnabledIfEnvironmentVariable(named = "TESSELLATE_BENCH", matches = "1")
public class SableHooksBench {

    private static final int CALLS = 5_000_000;

    @BeforeAll
    static void install() {
        // As the mod does at startup: flush each worker's batch when its region task ends.
        WorkerBatch.install();
    }

    /** A physics system whose block change costs about {@code work} cheap iterations. */
    public static class System {
        static volatile int work;
        long sink;
        // Stands in for the Rapier pipeline, whose patched methods lock it inside the system.
        final Object pipeline = new Object();

        public synchronized void handleBlockChange(SectionPos sectionPos, LevelChunkSection section,
                                                   int x, int y, int z, BlockState oldState,
                                                   BlockState newState) {
            long h = x * 31L + y;
            for (int i = 0, n = work; i < n; i++) {
                h = h * 6364136223846793005L + 1442695040888963407L;
            }
            synchronized (this.pipeline) {
                this.sink += h;
            }
        }
    }

    @AfterEach
    void stop() {
        RegionWorkers.stop();
    }

    @Test
    void perCallCost() throws Exception {
        System.work = 0;
        System system = new System();
        for (int round = 0; round < 3; round++) {
            report("direct, main", time(() -> {
                for (int i = 0; i < CALLS; i++) {
                    system.handleBlockChange(null, null, i, 0, 0, null, null);
                }
            }));
            report("hook, main (runAhead, no batch running)", time(() -> {
                for (int i = 0; i < CALLS; i++) {
                    SableHooks.physicsBlockChange(system, null, null, i, 0, 0, null, null);
                }
            }));
            report("direct, worker", onWorkers(1, () -> {
                for (int i = 0; i < CALLS; i++) {
                    system.handleBlockChange(null, null, i, 0, 0, null, null);
                }
            }));
            report("hook, worker (batched)", onWorkers(1, () -> {
                for (int i = 0; i < CALLS; i++) {
                    SableHooks.physicsBlockChange(system, null, null, i, 0, 0, null, null);
                }
            }));
            report("isWorkerThread", time(() -> {
                int n = 0;
                for (int i = 0; i < CALLS; i++) {
                    n += RegionWorkers.isWorkerThread() ? 1 : 0;
                }
                system.sink += n;
            }));
            report("anyTaskInFlight", time(() -> {
                int n = 0;
                for (int i = 0; i < CALLS; i++) {
                    n += RegionWorkers.anyTaskInFlight() ? 1 : 0;
                }
                system.sink += n;
            }));
        }
    }

    @Test
    void contended() throws Exception {
        int threads = Math.max(2, Runtime.getRuntime().availableProcessors() - 2);
        for (int work : new int[] {0, 50, 500}) {
            System.work = work;
            System system = new System();
            for (int round = 0; round < 2; round++) {
                int perThread = CALLS / threads;
                report(threads + " workers, work " + work + ", direct (lock per change)",
                    onWorkers(threads, () -> {
                        for (int i = 0; i < perThread; i++) {
                            system.handleBlockChange(null, null, i, 0, 0, null, null);
                        }
                    }));
                report(threads + " workers, work " + work + ", hook (batched)",
                    onWorkers(threads, () -> {
                        for (int i = 0; i < perThread; i++) {
                            SableHooks.physicsBlockChange(system, null, null, i, 0, 0, null, null);
                        }
                    }));
            }
        }
    }

    /**
     * How long the main thread waits for the physics system's monitor while every worker flushes
     * batches: taking it plainly, as the patched {@code tickPipelinePhysics} does, against going
     * ahead, as a main-thread block change does. Also times the pipeline's monitor, which a
     * ticket update's scene changes take.
     */
    @Test
    void mainThreadWaitForTheLock() throws Exception {
        int threads = Math.max(2, Runtime.getRuntime().availableProcessors() - 2);
        System.work = 2000;
        System system = new System();
        long single = time(() -> {
            for (int i = 0; i < 100_000; i++) {
                system.handleBlockChange(null, null, i, 0, 0, null, null);
            }
        });
        java.lang.System.out.printf("one change costs %.2f us%n", single / 100_000 / 1000.0);
        for (int mode : new int[] {0, 1, 2, 0, 1, 2}) {
            boolean ahead = mode == 1;
            java.util.concurrent.atomic.AtomicBoolean stop =
                new java.util.concurrent.atomic.AtomicBoolean();
            RegionWorkers.start();
            for (int t = 0; t < threads; t++) {
                RegionWorkers.submit(() -> {
                    for (int i = 0; !stop.get(); i++) {
                        SableHooks.physicsBlockChange(system, null, null, i, 0, 0, null, null);
                    }
                }, failure -> {
                });
            }
            Thread.sleep(200);
            long[] waits = new long[400];
            for (int i = 0; i < waits.length; i++) {
                long start = java.lang.System.nanoTime();
                if (ahead) {
                    WorkerBatch.runAhead(system, () -> system.sink++);
                } else {
                    // 0: the physics step (system monitor); 2: a ticket update (pipeline monitor).
                    synchronized (mode == 0 ? system : system.pipeline) {
                        system.sink++;
                    }
                }
                waits[i] = java.lang.System.nanoTime() - start;
                Thread.sleep(1);
            }
            stop.set(true);
            RegionWorkers.awaitIdle();
            RegionWorkers.stop();
            java.util.Arrays.sort(waits);
            java.lang.System.out.printf("%d workers flushing, main %s: wait p50 %.3f ms, "
                    + "p90 %.3f ms, p99 %.3f ms, max %.3f ms%n", threads,
                mode == 1 ? "going ahead" : mode == 0 ? "system monitor" : "pipeline monitor", waits[200] / 1e6, waits[360] / 1e6,
                waits[396] / 1e6, waits[399] / 1e6);
        }
    }

    private static void report(String what, long nanos) {
        java.lang.System.out.printf("%-60s %7.1f ns/change%n", what, nanos / (double) CALLS);
    }

    private static long time(Runnable body) {
        long start = java.lang.System.nanoTime();
        body.run();
        return java.lang.System.nanoTime() - start;
    }

    // Runs body as `count` region tasks at once; the batch flushes at each task's end.
    private static long onWorkers(int count, Runnable body) throws Exception {
        RegionWorkers.start();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch go = new CountDownLatch(1);
        for (int i = 0; i < count; i++) {
            RegionWorkers.submit(() -> {
                ready.countDown();
                try {
                    go.await();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                body.run();
            }, failure::set);
        }
        ready.await();
        long start = java.lang.System.nanoTime();
        go.countDown();
        RegionWorkers.awaitIdle();
        long nanos = java.lang.System.nanoTime() - start;
        if (failure.get() != null) {
            throw new AssertionError(failure.get());
        }
        return nanos;
    }
}
