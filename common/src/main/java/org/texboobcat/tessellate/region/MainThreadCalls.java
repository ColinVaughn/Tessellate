package org.texboobcat.tessellate.region;

import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.compat.WorkerBatch;

import javax.annotation.Nullable;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.Comparator;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;

/**
 * Lets region workers have the main thread do what only it can, and wait for the result. Above all
 * this is to load a chunk: in vanilla a tick that reads a block of an unloaded chunk waits for the
 * chunk, and so does a worker here. It touches nothing until {@link #ask} returns.
 *
 * The main thread answers where it waits for regions and between its own steps, in {@link #serve}.
 * It cannot do so in the middle of the chunk system or of a physics step, which go between
 * {@link #hold} and {@link #release}. There, a region whose worker waits here counts as idle, as
 * the main thread would otherwise wait for a region that waits for it. Vanilla too changes the
 * state of chunks while a tick waits for one. What it would not do in the middle of a tick, such as
 * to unload a chunk, asks {@link #keepsRegionsWaiting} first.
 */
public final class MainThreadCalls {

    private enum State { WAITING, RUNNING, COMMITTED, DONE, REFUSED }

    private static final long CHECK_NANOS = TimeUnit.MILLISECONDS.toNanos(50);
    static final long STUCK_NANOS = TimeUnit.SECONDS.toNanos(30);
    // How long this waits while the main thread does nothing that could lead here, and while another
    // thread needs a lock of this one. However long a region takes, the main thread gets here after
    // it. Shorter in tests.
    static volatile long stuckNanos = STUCK_NANOS;
    private static final long BLOCKING_NANOS = TimeUnit.SECONDS.toNanos(5);
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();

    private static final Queue<Request> WAITING = new ConcurrentLinkedQueue<>();
    private static final AtomicLong LOADED_CHUNKS = new AtomicLong();
    private static volatile boolean open = true;
    // The thread that started the workers.
    @Nullable
    private static volatile Thread mainThread;
    // Main thread only.
    private static int held;
    private static int unloading;
    @Nullable
    private static Request current;

    private MainThreadCalls() {
    }

    // Vanilla's own ticket for such a load ends with the next tick, and the region may go on.
    private static final class Ticket {
        private static final int TICKS = 20;
        private static final TicketType<ChunkPos> TYPE = TicketType.create(
            "tessellate_worker_load", Comparator.comparingLong(ChunkPos::toLong), TICKS);
    }

    // The workers in Request.await().
    private static final Set<Thread> ASKING = ConcurrentHashMap.newKeySet();

    static boolean isAsking(Thread thread) {
        return ASKING.contains(thread);
    }

    /** What a worker waits for. */
    static final class Request {
        private final Supplier<?> call;
        @Nullable
        private final RegionWorkers.Batch batch;
        private final Thread worker = Thread.currentThread();
        private final AtomicReference<State> state = new AtomicReference<>(State.WAITING);
        // Written before the state is DONE.
        @Nullable
        private Object result;
        @Nullable
        private Throwable failure;
        private long stuck;
        private long blocking;
        private int holdingUp;

        // With the batch that the worker runs a task of, if it does.
        Request(Supplier<?> call, @Nullable RegionWorkers.Batch batch) {
            this.call = call;
            this.batch = batch;
        }

        boolean isOpen() {
            State now = this.state.get();
            return now != State.DONE && now != State.REFUSED;
        }

        boolean refuse() {
            boolean refused = this.state.compareAndSet(State.WAITING, State.REFUSED)
                || this.state.compareAndSet(State.RUNNING, State.REFUSED);
            WAITING.remove(this);
            LockSupport.unpark(this.worker);
            return refused;
        }

        private void run() {
            if (!this.state.compareAndSet(State.WAITING, State.RUNNING)) {
                return;
            }
            Request outer = current;
            current = this;
            held++;
            try {
                this.result = this.call.get();
            } catch (Throwable t) {
                this.failure = t;
            } finally {
                held--;
                current = outer;
                if (!this.state.compareAndSet(State.COMMITTED, State.DONE)) {
                    this.state.compareAndSet(State.RUNNING, State.DONE);
                }
                LockSupport.unpark(this.worker);
            }
        }

        // The worker. False if it gets no answer.
        private boolean await() {
            ASKING.add(this.worker);
            try {
                return awaitAnswer();
            } finally {
                ASKING.remove(this.worker);
            }
        }

        private boolean awaitAnswer() {
            boolean interrupted = false;
            while (isOpen()) {
                long before = System.nanoTime();
                LockSupport.parkNanos(this, CHECK_NANOS);
                interrupted |= Thread.interrupted();
                long waited = System.nanoTime() - before;
                if (waited >= CHECK_NANOS && isOpen() && mustGiveUp(waited)) {
                    refuse();
                }
            }
            if (interrupted) {
                this.worker.interrupt();
            }
            return this.state.get() == State.DONE;
        }

        private boolean mustGiveUp(long waited) {
            boolean blocks = blocksAnyThread();
            // Must happen twice in a row: a thread may be about to get a lock that was just
            // released.
            this.holdingUp = blocks && mainThreadWaitsForWorkers() ? this.holdingUp + 1 : 0;
            this.blocking = blocks ? this.blocking + waited : 0L;
            // Decays instead of resetting, because a stuck thread still wakes up now and then.
            this.stuck = Math.max(0L, this.stuck + (isStuck() ? waited : -waited));
            return this.holdingUp >= 2 || this.blocking > BLOCKING_NANOS || this.stuck > stuckNanos;
        }

        // Whether a thread needs a lock that this worker holds. Regions that wait for a TickLock can
        // wait: the main thread knows of them.
        private boolean blocksAnyThread() {
            long own = this.worker.threadId();
            for (ThreadInfo thread : THREADS.getThreadInfo(THREADS.getAllThreadIds())) {
                if (thread != null && thread.getLockOwnerId() == own
                    && (thread.getThreadId() == mainThread.threadId()
                        || !TickLock.isWaiting(thread.getThreadId()))) {
                    return true;
                }
            }
            return false;
        }

        // Then a lock of this worker can keep it from this call, or from the end of it, for good:
        // it is the main thread that needs the lock, or a worker it waits for.
        private boolean mainThreadWaitsForWorkers() {
            ThreadInfo main = THREADS.getThreadInfo(mainThread.threadId());
            return main != null && main.getLockOwnerId() == this.worker.threadId()
                || LockSupport.getBlocker(mainThread) instanceof RegionGate
                || this.batch != null && this.state.get() == State.WAITING;
        }

        // Whether the main thread is neither at work, nor waiting for a chunk, which vanilla names a
        // string for, nor for a region or a batch that is at work.
        private static boolean isStuck() {
            Object blocker = LockSupport.getBlocker(mainThread);
            return !(blocker instanceof String)
                && !(blocker instanceof RegionGate gate && gate.isAtWork())
                && !TickLock.isAtWork(mainThread) && !RegionWorkers.isAwaitedBatchAtWork();
        }
    }

    /** On a worker, has the main thread load the chunk. Null as for {@link #ask}. */
    @Nullable
    public static ChunkAccess loadChunk(ServerLevel level, int x, int z, ChunkStatus status) {
        return ask(() -> {
            ServerChunkCache chunks = level.getChunkSource();
            ChunkPos pos = new ChunkPos(x, z);
            chunks.addRegionTicket(Ticket.TYPE, pos, 0, pos);
            ChunkAccess chunk = chunks.getChunk(x, z, status, true);
            LOADED_CHUNKS.incrementAndGet();
            return chunk;
        });
    }

    /**
     * On a worker, has the main thread run the call and waits for its result. Null if it cannot
     * wait here: without a region that could count as idle, or with a lock the main thread needs.
     */
    @Nullable
    @SuppressWarnings("unchecked")
    static <T> T ask(Supplier<T> call) {
        RegionGate gate = RegionWorkers.runningGate();
        RegionWorkers.Batch batch = RegionWorkers.runningBatch();
        if (!mayWait(gate, batch)) {
            return null;
        }
        long start = System.nanoTime();
        // The main thread may change what this region has in its batch still.
        RegionWorkers.flushNow();
        Request request = new Request(call, gate == null ? batch : null);
        boolean done = RegionPause.withoutHeldLocks(() ->
            gate == null ? batch.await(request) : awaitIn(gate, request));
        RegionWorkers.addWaited(System.nanoTime() - start);
        if (request.failure != null) {
            throw new IllegalStateException("the main thread failed at a call of a region worker",
                request.failure);
        }
        return done ? (T) request.result : null;
    }

    /**
     * Runs the call on the main thread and waits for its result. It runs right here if this is not
     * a worker, or if the worker cannot wait. The caller must hold no lock that the call could
     * need, except through {@link RegionPause}: once the call has begun, the worker waits until it
     * ends.
     */
    public static <T> T onMainThread(Supplier<T> call) {
        return onMainThread(call, call);
    }

    /**
     * As {@link #onMainThread(Supplier)}, but runs {@code otherwise} on a worker that cannot wait.
     */
    public static <T> T onMainThread(Supplier<T> call, Supplier<T> otherwise) {
        if (!RegionWorkers.isWorkerThread()) {
            return call.get();
        }
        AtomicReference<T> answer = ask(() ->
            commit() ? new AtomicReference<>(call.get()) : null);
        return answer == null ? otherwise.get() : answer.get();
    }

    /**
     * As {@link #onMainThread(Supplier)}, for a change that only the main thread may make. If the
     * worker cannot wait, the change runs after the region's tick.
     */
    public static void changeOnMainThread(Runnable change) {
        onMainThread(() -> {
            change.run();
            return null;
        }, () -> {
            TessellateApi.executeOnMainThread(change);
            return null;
        });
    }

    /**
     * Runs a change during which the main thread answers no worker calls, even while waiting for a
     * region, as they could change the same state. Other threads just run it.
     */
    public static <T> T undisturbed(Supplier<T> change) {
        boolean held = hold();
        try {
            return change.get();
        } finally {
            release(held);
        }
    }

    private static boolean mayWait(@Nullable RegionGate gate, @Nullable RegionWorkers.Batch batch) {
        // The main thread is blocked on a running batch and could never answer.
        if (!open || WorkerBatch.isRunning() || RegionWorkers.isRetiredWorker()) {
            return false;
        }
        return gate != null || batch != null && batch.mayWait();
    }

    /**
     * In a call for a worker, before it changes anything that the worker would otherwise change
     * itself: from here on, the worker waits for the end of it. False if it has given up already.
     */
    static boolean commit() {
        return current != null && current.state.compareAndSet(State.RUNNING, State.COMMITTED);
    }

    private static boolean awaitIn(RegionGate gate, Request request) {
        // In this order: while the region counts as idle for this, keepsRegionsWaiting() says so.
        WAITING.add(request);
        gate.waitFor(request);
        try {
            LockSupport.unpark(mainThread);
            if (!open) {
                request.refuse();
            }
            return request.await();
        } finally {
            gate.waitFor((Request) null);
        }
    }

    // For a batch, whose main thread takes the request from the batch.
    static boolean await(Request request) {
        return request.await();
    }

    static void run(Request request) {
        request.run();
    }

    /** Main thread, where it may load chunks: does what workers wait for. */
    public static void serve() {
        while (canServe()) {
            Request request = WAITING.poll();
            if (request != null) {
                request.run();
            }
        }
    }

    // Whether this thread is the main thread, may do that now, and has something to do.
    static boolean canServe() {
        return !WAITING.isEmpty() && Thread.currentThread() == mainThread && held == 0;
    }

    /**
     * Begins work of the main thread that must not load chunks in the middle, until
     * {@link #release}, which must follow if this returns true.
     */
    public static boolean hold() {
        if (Thread.currentThread() != mainThread) {
            return false;
        }
        held++;
        return true;
    }

    /**
     * Does what workers wait for already, and then begins to unload what must not be unloaded in
     * the middle of a region's tick. As {@link #hold}, with {@link #endUnloads} at the end.
     */
    public static boolean beginUnloads() {
        serve();
        boolean held = hold();
        if (held) {
            unloading++;
        }
        return held;
    }

    public static void endUnloads(boolean wasHeld) {
        if (wasHeld) {
            unloading--;
        }
        release(wasHeld);
    }

    /** Whether this is the main thread between {@link #beginUnloads} and {@link #endUnloads}. */
    public static boolean isUnloading() {
        return unloading > 0 && Thread.currentThread() == mainThread;
    }

    public static void release(boolean wasHeld) {
        if (wasHeld) {
            held--;
        }
    }

    // Main thread only.
    static boolean isHeld() {
        return held > 0;
    }

    /**
     * Main thread: whether a region that counts as idle may be in the middle of its tick, waiting
     * for something the main thread cannot do here. If not, one it has just waited for is idle.
     */
    public static boolean keepsRegionsWaiting() {
        return isHeld() && (current != null || !WAITING.isEmpty());
    }

    public static long loadedChunks() {
        return LOADED_CHUNKS.get();
    }

    // Main thread.
    static void start() {
        mainThread = Thread.currentThread();
        WAITING.clear();
        LOADED_CHUNKS.set(0);
        held = 0;
        unloading = 0;
        current = null;
        open = true;
    }

    // The main thread waits for the workers to end from here on.
    static void stop() {
        open = false;
        for (Request request : WAITING) {
            request.refuse();
        }
    }
}
