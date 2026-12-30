package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.CompatibilityReporter;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

public final class RegionWorkers {

    private static final Logger LOGGER = LogUtils.getLogger();

    // Async region tasks run on pool. Barrier batches (spawning, barrier-mode ticks, scheduled
    // tick drains) get their own threads: on a shared FIFO pool they would queue behind async
    // regions that overran, and the main thread waiting on the batch would stall with them.
    //
    // An async region that runs on makes room for waiting ones after this long, so a few slow
    // regions cannot keep every worker from the rest. An urgent one only does so for others like it.
    private static final long TURN_NANOS = TimeUnit.MILLISECONDS.toNanos(5);
    static final long LIVE = Long.MIN_VALUE;
    private static ExecutorService pool;
    private static ExecutorService barrierPool;
    private static int poolSize;
    // Replaced each session, so a task stuck past stop() can neither hold up the next session's
    // awaitIdle nor push its count below zero when it finally ends.
    private static volatile TaskTracker tasks = new TaskTracker();
    private static volatile Session session = new Session();
    private static boolean mainTicksBlocks;
    // Run before a task counts as finished, so its waiters see whatever the hooks flush.
    private static final List<Runnable> TASK_END_HOOKS = new CopyOnWriteArrayList<>();
    // Run at the end of a task too, before those.
    private static final List<Runnable> FLUSH_HOOKS = new CopyOnWriteArrayList<>();
    private static volatile BooleanSupplier beforeMainThreadWait = () -> false;
    private static volatile Runnable afterMainThreadWait = () -> { };
    // A hook failure from runTaskEndHooksNow or flushNow, kept for runTask to report with the task's own.
    private static final ThreadLocal<Throwable> EARLY_HOOK_FAILURE = new ThreadLocal<>();

    private RegionWorkers() {
    }

    private static final class Session {
        // Holds PoolTasks only.
        private final PriorityBlockingQueue<Runnable> waiting = new PriorityBlockingQueue<>();
        private final AtomicLong submitted = new AtomicLong();
        private volatile boolean retired;

        // An urgent region would only go ahead of the others again.
        private boolean hasWaiting(boolean urgentOnly) {
            Runnable first = this.waiting.peek();
            return first != null && (!urgentOnly || ((PoolTask) first).urgent());
        }
    }

    // In the order they were submitted, urgent ones first.
    private record PoolTask(Runnable body, boolean urgent, long number)
        implements Runnable, Comparable<PoolTask> {

        @Override
        public void run() {
            this.body.run();
        }

        @Override
        public int compareTo(PoolTask other) {
            return this.urgent != other.urgent
                ? Boolean.compare(other.urgent, this.urgent)
                : Long.compare(this.number, other.number);
        }
    }

    // Lets the guard and the chunk-access fast path identify a worker with one instanceof check.
    public static final class WorkerThread extends Thread implements PhaseStats.WorkerMarker {
        private final int index;
        private final Session session;
        // The region this thread is running, if it can stop early. Used by this thread only.
        private RegionGate running;
        private long runningSince;
        private long gameTime = LIVE;
        // Once a run was told to stop, it is told so until it ends. Else a part of the region's tick
        // that has stopped would look finished to the next one.
        private boolean stopping;
        private boolean tickingBlocks;
        private final WorkerChunkCache chunks = new WorkerChunkCache();
        // The batch this thread runs a task of, and how long it has waited for
        // the main thread.
        private Batch batch;
        private long waited;

        WorkerThread(Runnable target, String name, int index, Session session) {
            super(target, name);
            this.index = index;
            this.session = session;
            setDaemon(true);
        }

        int index() {
            return this.index;
        }

        private boolean shouldStop() {
            // The queue has a lock that all workers share, so it is the last thing to ask.
            this.stopping |= this.running != null && (this.running.stopRequested()
                || System.nanoTime() - this.runningSince > TURN_NANOS
                    && this.session.hasWaiting(this.running.isUrgent()));
            return this.stopping;
        }
    }

    // The game time that code on this thread sees from now on, or LIVE for the current one.
    //
    // A region that needs several server ticks for one of its own sees the same time in all of it, as
    // it would in vanilla.
    static void useGameTime(long gameTime) {
        if (Thread.currentThread() instanceof WorkerThread worker) {
            worker.gameTime = gameTime;
        }
    }

    public static long gameTime(long current) {
        return Thread.currentThread() instanceof WorkerThread worker && worker.gameTime != LIVE
            ? worker.gameTime
            : current;
    }

    // The current game time, whatever code on this thread sees.
    static long withLiveGameTime(LongSupplier time) {
        if (!(Thread.currentThread() instanceof WorkerThread worker)) {
            return time.getAsLong();
        }
        long seen = worker.gameTime;
        worker.gameTime = LIVE;
        try {
            return time.getAsLong();
        } finally {
            worker.gameTime = seen;
        }
    }

    static void tickingBlocks(boolean ticking) {
        if (Thread.currentThread() instanceof WorkerThread worker) {
            worker.tickingBlocks = ticking;
        } else {
            mainTicksBlocks = ticking;
        }
    }

    /**
     * Whether this thread runs scheduled ticks, chunk ticks or block events now. The level itself is
     * past them by the time its regions tick.
     */
    public static boolean isTickingBlocks() {
        return Thread.currentThread() instanceof WorkerThread worker
            ? worker.tickingBlocks
            : mainTicksBlocks;
    }

    @Nullable
    static RegionGate runningGate() {
        return Thread.currentThread() instanceof WorkerThread worker ? worker.running : null;
    }

    @Nullable
    public static WorkerChunkCache chunkCache() {
        return Thread.currentThread() instanceof WorkerThread worker && worker.running != null
            ? worker.chunks
            : null;
    }

    @Nullable
    static Batch runningBatch() {
        return Thread.currentThread() instanceof WorkerThread worker ? worker.batch : null;
    }

    // System.nanoTime(), without the time this worker has waited for the main thread. A region is
    // not slower for that.
    static long workNanos() {
        return Thread.currentThread() instanceof WorkerThread worker
            ? System.nanoTime() - worker.waited
            : System.nanoTime();
    }

    static void addWaited(long nanos) {
        if (Thread.currentThread() instanceof WorkerThread worker) {
            worker.waited += nanos;
            worker.runningSince += nanos;
        }
    }

    static void beginRun(RegionGate gate) {
        if (Thread.currentThread() instanceof WorkerThread worker) {
            worker.running = gate;
            worker.chunks.clear();
            gate.runsOn(worker);
            worker.runningSince = System.nanoTime();
        }
    }

    static void endRun() {
        if (Thread.currentThread() instanceof WorkerThread worker) {
            if (worker.running != null) {
                worker.running.runsOn(null);
            }
            worker.running = null;
            worker.stopping = false;
            worker.chunks.clear();
        }
    }

    // Whether the region on this thread should stop where it is and leave the rest for its next
    // turn. Asked after every entity, block entity, scheduled tick, block event and chunk. Always
    // false on the main thread and in barrier mode, which finish what they start.
    public static boolean shouldStop() {
        return Thread.currentThread() instanceof WorkerThread worker && worker.shouldStop();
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
        RegionGate.forgetAll();
        RegionPause.end();
        MainThreadCalls.start();
        AtomicInteger counter = new AtomicInteger();
        ThreadFactory factory = runnable -> {
            int index = counter.getAndIncrement();
            return new WorkerThread(runnable, "tessellate-region-" + index, index, current);
        };
        pool = new ThreadPoolExecutor(poolSize, poolSize, 0L, TimeUnit.MILLISECONDS,
            current.waiting, factory);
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
        // Left over if the server stopped in the middle of one.
        RegionPause.end();
        MainThreadCalls.stop();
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
    public static void submit(Runnable task, Consumer<Throwable> onFailure) {
        submit(task, onFailure, false);
    }

    // Ahead of everything that was submitted the usual way.
    static void submitFirst(Runnable task, Consumer<Throwable> onFailure) {
        submit(task, onFailure, true);
    }

    private static void submit(Runnable task, Consumer<Throwable> onFailure, boolean urgent) {
        TaskTracker tracker = tasks;
        tracker.started();
        try {
            pool.execute(new PoolTask(() -> {
                try {
                    Throwable failure = runTask(task);
                    if (failure != null) {
                        onFailure.accept(failure);
                    }
                } finally {
                    tracker.finished();
                }
            }, urgent, session.submitted.getAndIncrement()));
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
     * Runs {@code hook} as {@link #onTaskEnd} does, and also before a worker waits in the middle of
     * its task in a way that lets the main thread go on: for work that a task collects and that the
     * main thread must find done.
     */
    public static void onFlush(Runnable hook) {
        FLUSH_HOOKS.add(hook);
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
            PhaseStats.measure(PhaseStats.Phase.REGION_WAITS, wait);
        } finally {
            if (notified) {
                afterMainThreadWait.run();
            }
        }
    }

    static void removeTaskEndHook(Runnable hook) {
        TASK_END_HOOKS.remove(hook);
    }

    static void removeFlushHook(Runnable hook) {
        FLUSH_HOOKS.remove(hook);
    }

    /**
     * Runs the end-of-task hooks early, for a task that releases something others wait on (e.g. a
     * region claim) before it returns, so flushed work lands before the release. Call from inside
     * the task; a hook failure is reported with the task's.
     */
    public static void runTaskEndHooksNow() {
        keepFailure(runHooks(EARLY_HOOK_FAILURE.get()));
    }

    /** Runs the flush hooks alone, before a wait in the middle of a task. */
    static void flushNow() {
        keepFailure(runHooks(FLUSH_HOOKS, EARLY_HOOK_FAILURE.get()));
    }

    private static void keepFailure(Throwable failure) {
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
        return runHooks(TASK_END_HOOKS, runHooks(FLUSH_HOOKS, earlier));
    }

    private static Throwable runHooks(List<Runnable> hooks, Throwable earlier) {
        Throwable failure = earlier;
        for (Runnable hook : hooks) {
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
            RegionGate.awaitAll();
            if (RegionPause.isRunning() || MainThreadCalls.keepsRegionsWaiting()) {
                // What is left sits the section out, and the main thread is in the middle of it.
                return;
            }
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

        Batch batch = new Batch(tasks.size(), !MainThreadCalls.isHeld());
        for (Runnable task : tasks) {
            submit(task, batch);
        }

        batch.awaitEnd();
        throwFailures(batch.failures);
    }

    private static void runSerial(List<Runnable> tasks) {
        for (Runnable task : tasks) {
            task.run();
        }
    }

    private static void submit(Runnable task, Batch batch) {
        barrierPool.execute(() -> {
            WorkerThread worker = (WorkerThread) Thread.currentThread();
            batch.begin();
            worker.batch = batch;
            Throwable failure = null;
            try {
                failure = runTask(task);
            } finally {
                worker.batch = null;
                batch.end(failure);
            }
        });
    }

    // The batch that the main thread waits for right now.
    @Nullable
    private static volatile Batch awaited;

    // Whether the main thread waits for a batch that gets on.
    static boolean isAwaitedBatchAtWork() {
        Batch batch = awaited;
        return batch != null && batch.isAtWork();
    }

    // Tasks that the main thread waits for. If all that have begun wait for it, it does what they
    // wait for before any goes on.
    static final class Batch {
        private final List<Throwable> failures = new ArrayList<>();
        private final Set<MainThreadCalls.Request> waiting = new LinkedHashSet<>();
        private final boolean mayWait;
        private final Set<Thread> threads = ConcurrentHashMap.newKeySet();
        private int left;
        private int running;
        // How many of the running ones wait for a lock in lock().
        private int locking;
        private boolean serving;

        Batch(int tasks, boolean mayWait) {
            this.left = tasks;
            this.mayWait = mayWait;
        }

        boolean mayWait() {
            return this.mayWait;
        }

        private synchronized void begin() {
            awaitServed();
            this.running++;
            this.threads.add(Thread.currentThread());
        }

        // Whether a task of it gets on.
        private boolean isAtWork() {
            for (Thread thread : this.threads) {
                if (TickLock.isAtWork(thread)) {
                    return true;
                }
            }
            return false;
        }

        private synchronized void end(@Nullable Throwable failure) {
            if (failure != null) {
                this.failures.add(failure);
            }
            this.threads.remove(Thread.currentThread());
            this.running--;
            this.left--;
            notifyAll();
        }

        private void awaitServed() {
            boolean interrupted = false;
            while (this.serving) {
                try {
                    wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        // A worker of the batch. It touches nothing meanwhile, so the main thread need not wait for
        // it, which would be for good if the lock's owner waits for the main thread.
        void lock(ReentrantLock lock) {
            synchronized (this) {
                this.locking++;
                notifyAll();
            }
            lock.lock();
            synchronized (this) {
                this.locking--;
                awaitServed();
            }
        }

        // A worker of the batch. False if it gets no answer.
        boolean await(MainThreadCalls.Request request) {
            synchronized (this) {
                this.waiting.add(request);
                notifyAll();
            }
            boolean done = MainThreadCalls.await(request);
            synchronized (this) {
                this.waiting.remove(request);
                if (done) {
                    awaitServed();
                }
            }
            return done;
        }

        private void awaitEnd() {
            List<MainThreadCalls.Request> requests;
            while (!(requests = nextRequests()).isEmpty()) {
                try {
                    requests.forEach(MainThreadCalls::run);
                } finally {
                    endServing(requests);
                }
            }
        }

        // Empty once all tasks have ended.
        private synchronized List<MainThreadCalls.Request> nextRequests() {
            while (this.left > 0) {
                if (!this.waiting.isEmpty()
                    && this.waiting.size() + this.locking == this.running) {
                    this.serving = true;
                    return List.copyOf(this.waiting);
                }
                awaited = this;
                long start = PhaseStats.begin(PhaseStats.Phase.REGION_WAITS);
                try {
                    wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted waiting for region workers", e);
                } finally {
                    PhaseStats.end(PhaseStats.Phase.REGION_WAITS, start);
                    awaited = null;
                }
            }
            return List.of();
        }

        // Removes only the served requests: a task that gave up may already have queued a new one.
        private synchronized void endServing(List<MainThreadCalls.Request> served) {
            served.forEach(this.waiting::remove);
            this.serving = false;
            notifyAll();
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
