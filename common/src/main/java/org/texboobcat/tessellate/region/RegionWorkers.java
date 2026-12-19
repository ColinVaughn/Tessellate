package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.CompatibilityReporter;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

public final class RegionWorkers {

    private static final Logger LOGGER = LogUtils.getLogger();

    // Async region tasks run on pool. Barrier batches (spawning, barrier-mode ticks, scheduled
    // tick drains) get their own threads: on a shared FIFO pool they would queue behind async
    // regions that overran, and the main thread waiting on the batch would stall with them.
    private static ExecutorService pool;
    private static ExecutorService barrierPool;
    private static int poolSize;
    // Replaced each session, so a task stuck past stop() can neither hold up the next session's
    // awaitIdle nor push its count below zero when it finally ends.
    private static volatile TaskTracker tasks = new TaskTracker();
    private static volatile Session session = new Session();
    // Run before a task counts as finished, so its waiters see whatever the hooks flush.
    private static final List<Runnable> TASK_END_HOOKS = new CopyOnWriteArrayList<>();
    private static volatile BooleanSupplier beforeMainThreadWait = () -> false;
    private static volatile Runnable afterMainThreadWait = () -> { };
    // A hook failure from runTaskEndHooksNow, kept for runTask to report with the task's own.
    private static final ThreadLocal<Throwable> EARLY_HOOK_FAILURE = new ThreadLocal<>();

    private RegionWorkers() {
    }

    private static final class Session {
        private volatile boolean retired;
    }

    // Lets the guard and the chunk-access fast path identify a worker with one instanceof check.
    public static final class WorkerThread extends Thread implements PhaseStats.WorkerMarker {
        private final int index;
        private final Session session;

        WorkerThread(Runnable target, String name, int index, Session session) {
            super(target, name);
            this.index = index;
            this.session = session;
            setDaemon(true);
        }

        int index() {
            return this.index;
        }
    }

    public static boolean isWorkerThread() {
        return Thread.currentThread() instanceof WorkerThread;
    }

    // A worker from a stopped session that outlived the shutdown timeout.
    public static boolean isRetiredWorker() {
        return Thread.currentThread() instanceof WorkerThread worker && worker.session.retired;
    }

    public static int currentWorkerIndex() {
        return Thread.currentThread() instanceof WorkerThread worker ? worker.index() : -1;
    }

    public static synchronized void start() {
        if (pool != null) {
            return;
        }
        int configured = Config.workerThreads;
        poolSize = configured > 0
            ? configured
            : Math.max(1, Runtime.getRuntime().availableProcessors() - 2);

        Session current = new Session();
        session = current;
        tasks = new TaskTracker();
        AtomicInteger counter = new AtomicInteger();
        ThreadFactory factory = runnable -> {
            int index = counter.getAndIncrement();
            return new WorkerThread(runnable, "tessellate-region-" + index, index, current);
        };
        pool = Executors.newFixedThreadPool(poolSize, factory);
        // Barrier workers share index numbers with the async ones; the index only picks a colour.
        AtomicInteger barrierCounter = new AtomicInteger();
        ThreadFactory barrierFactory = runnable -> {
            int index = barrierCounter.getAndIncrement();
            return new WorkerThread(runnable, "tessellate-barrier-" + index, index, current);
        };
        barrierPool = Executors.newFixedThreadPool(poolSize, barrierFactory);
        LOGGER.info("tessellate: started {} region worker thread(s)", poolSize);
    }

    public static void stop() {
        stop(10);
    }

    // stageSeconds bounds each of the two shutdown waits.
    static synchronized void stop(long stageSeconds) {
        if (pool == null) {
            return;
        }
        pool.shutdown();
        barrierPool.shutdown();
        try {
            if (!awaitTermination(stageSeconds)) {
                pool.shutdownNow();
                barrierPool.shutdownNow();
                if (!awaitTermination(stageSeconds)) {
                    LOGGER.warn("tessellate: region workers did not shut down within {}s; "
                        + "work they queue from now on is dropped", stageSeconds * 2);
                }
            }
        } catch (InterruptedException e) {
            pool.shutdownNow();
            barrierPool.shutdownNow();
            Thread.currentThread().interrupt();
        }
        session.retired = true;
        pool = null;
        barrierPool = null;
    }

    private static boolean awaitTermination(long seconds) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        boolean done = pool.awaitTermination(seconds, TimeUnit.SECONDS);
        long left = Math.max(0L, deadline - System.nanoTime());
        return barrierPool.awaitTermination(left, TimeUnit.NANOSECONDS) && done;
    }

    public static int poolSize() {
        return poolSize;
    }

    public static boolean isRunning() {
        return pool != null && !pool.isShutdown();
    }

    // No barrier: a region that overruns just gets no new task until it finishes, while the others
    // keep ticking. With runAllAndWait, one slow region holds up the whole server.
    public static void submit(Runnable task, java.util.function.Consumer<Throwable> onFailure) {
        TaskTracker tracker = tasks;
        tracker.started();
        try {
            pool.execute(() -> {
                try {
                    Throwable failure = runTask(task);
                    if (failure != null) {
                        onFailure.accept(failure);
                    }
                } finally {
                    tracker.finished();
                }
            });
        } catch (RuntimeException | Error e) {
            // execute() starts threads lazily and can throw OutOfMemoryError too. The task never
            // ran, and leaving it counted would hang the next awaitIdle().
            tracker.finished();
            throw e;
        }
    }

    /**
     * Runs {@code hook} on the worker thread at the end of every region task, after the task and
     * before anything waiting for it is released, including when the task failed.
     */
    public static void onTaskEnd(Runnable hook) {
        TASK_END_HOOKS.add(hook);
    }

    /**
     * Sets what runs when a non-worker thread is about to block until a region, or every region,
     * finishes its task: {@code before} returns whether {@code after} must run when the wait ends.
     * Lets code that may hold a lock a flushing worker needs release those workers first.
     */
    public static void onMainThreadWait(BooleanSupplier before, Runnable after) {
        beforeMainThreadWait = before;
        afterMainThreadWait = after;
    }

    /** Runs {@code wait}, which blocks until regions finish, between the wait hooks. */
    static void blockForRegions(Runnable wait) {
        boolean notified = beforeMainThreadWait.getAsBoolean();
        try {
            wait.run();
        } finally {
            if (notified) {
                afterMainThreadWait.run();
            }
        }
    }

    static void removeTaskEndHook(Runnable hook) {
        TASK_END_HOOKS.remove(hook);
    }

    /**
     * Runs the end-of-task hooks early, for a task that releases something others wait on (e.g. a
     * region claim) before it returns, so flushed work lands before the release. Call from inside
     * the task; a hook failure is reported with the task's.
     */
    public static void runTaskEndHooksNow() {
        Throwable failure = runHooks(EARLY_HOOK_FAILURE.get());
        if (failure != null) {
            EARLY_HOOK_FAILURE.set(failure);
        }
    }

    // The task's failure, with any hook failure attached, or null. Every hook runs either way.
    static Throwable runTask(Runnable task) {
        Throwable failure = null;
        try {
            task.run();
        } catch (Throwable t) {
            failure = t;
        }
        Throwable early = EARLY_HOOK_FAILURE.get();
        if (early != null) {
            EARLY_HOOK_FAILURE.remove();
            if (failure == null) {
                failure = early;
            } else if (failure != early) {
                failure.addSuppressed(early);
            }
        }
        return runHooks(failure);
    }

    private static Throwable runHooks(Throwable earlier) {
        Throwable failure = earlier;
        for (Runnable hook : TASK_END_HOOKS) {
            try {
                hook.run();
            } catch (Throwable t) {
                if (failure == null) {
                    failure = t;
                } else if (failure != t) {
                    // The JVM can rethrow one preallocated exception; self-suppression throws.
                    failure.addSuppressed(t);
                }
            }
        }
        return failure;
    }

    public static int activeTasks() {
        return tasks.active();
    }

    public static boolean anyTaskInFlight() {
        return tasks.active() > 0;
    }

    // Barrier ticks run every region without claiming it. Async mode can switch off mid-session
    // (e.g. a fallback), and without this a leftover async task and the barrier tick would tick the
    // same region at once.
    public static void awaitAsyncTasks() {
        if (anyTaskInFlight()) {
            awaitIdle();
        }
    }

    public static void awaitIdle() {
        if (isWorkerThread()) {
            throw new IllegalStateException("a region worker cannot wait for the region pool");
        }
        TaskTracker tracker = tasks;
        if (tracker.active() > 0) {
            blockForRegions(tracker::awaitIdle);
        }
    }

    // JDK-only so the wait invariant remains unit-testable without a Minecraft runtime.
    static final class TaskTracker {
        private final AtomicInteger active = new AtomicInteger();

        void started() {
            synchronized (this) {
                this.active.incrementAndGet();
            }
        }

        void finished() {
            synchronized (this) {
                if (this.active.decrementAndGet() == 0) {
                    this.notifyAll();
                }
            }
        }

        int active() {
            return this.active.get();
        }

        void awaitIdle() {
            synchronized (this) {
                while (this.active.get() > 0) {
                    try {
                        this.wait();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("interrupted waiting for region workers", e);
                    }
                }
            }
        }
    }

    public static void runAllAndWait(List<Runnable> tasks) {
        if (tasks.isEmpty()) {
            return;
        }
        if (!isRunning() || tasks.size() == 1) {
            runSerial(tasks);
            return;
        }

        CountDownLatch latch = new CountDownLatch(tasks.size());
        List<Throwable> failures = new ArrayList<>();
        for (Runnable task : tasks) {
            submitAndCountDown(task, latch, failures);
        }

        await(latch);
        throwFailures(failures);
    }

    private static void runSerial(List<Runnable> tasks) {
        for (Runnable task : tasks) {
            task.run();
        }
    }

    private static void submitAndCountDown(Runnable task, CountDownLatch latch,
                                            List<Throwable> failures) {
        barrierPool.execute(() -> {
            try {
                Throwable failure = runTask(task);
                if (failure != null) {
                    synchronized (failures) {
                        failures.add(failure);
                    }
                }
            } finally {
                latch.countDown();
            }
        });
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted waiting for region workers", e);
        }
    }

    private static void throwFailures(List<Throwable> failures) {
        synchronized (failures) {
            if (!failures.isEmpty()) {
                Throwable first = failures.get(0);
                for (int i = 1; i < failures.size(); i++) {
                    first.addSuppressed(failures.get(i));
                }
                CompatibilityReporter.report("region-worker", "worker-failure",
                    "region tick failed on a worker thread", first);
                throw new IllegalStateException("region tick failed on a worker thread", first);
            }
        }
    }
}
