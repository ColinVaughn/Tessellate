package org.texboobcat.tessellate.compat;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Buffers a region worker's calls into lock-guarded mod code and runs them under one lock
 * acquisition when the buffer fills or the region task ends, instead of contending once per call.
 *
 * Only for calls whose effects nothing reads before the task ends and whose order across
 * threads doesn't matter; per-thread order is kept. Non-batching threads (the main thread) use
 * {@link #runAhead} so they wait for at most one in-flight call rather than a whole batch.
 *
 * A worker must never be blocked on a lock held by a thread that may wait for the worker's
 * region: the region is released only after the batch is flushed. So a thread going ahead first
 * waits for the workers already taking a lock to let go, and workers that come later wait outside
 * the lock instead of on it. While a thread ahead waits for a region, or holds a lock it may wait
 * for regions under ({@link #enterExclusive}), workers hand their calls over rather than wait;
 * the next thread to take the lock through this class runs them first, in order.
 */
public final class WorkerBatch {

    // Tuned with tools/bench_sable.py; 32 and 512 were both slower.
    static final int CAPACITY = 128;

    private static final Runnable NOTHING = () -> { };
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final WorkerBatch INSTANCE = new WorkerBatch(RegionWorkers::isWorkerThread,
        failure -> RegionTracker.degradeToSerial(
            "a region's change failed when applied after the main thread's", failure));
    private static final AtomicBoolean INSTALLED =
        new AtomicBoolean();

    private final BooleanSupplier batching;
    private final ThreadLocal<Buffer> buffers = ThreadLocal.withInitial(Buffer::new);
    private final ThreadLocal<Ahead> aheadState = ThreadLocal.withInitial(Ahead::new);
    // Threads going ahead or holding a lock exclusively. Global rather than per lock so the check
    // after each call stays one atomic read; batches under unrelated locks pause too.
    private final AtomicInteger goingAhead = new AtomicInteger();
    // Workers past the goingAhead check that have not yet let go of the lock they took.
    private final AtomicInteger acquiring = new AtomicInteger();
    // Threads ahead that may wait for a region now: workers hand calls over instead of waiting.
    private final AtomicInteger handingOff = new AtomicInteger();
    private final Set<Thread> parked = ConcurrentHashMap.newKeySet();
    // Calls handed over, per lock (locks compare by identity: none override equals).
    private final ConcurrentHashMap<Object, Queue<Runnable>> handedOver =
        new ConcurrentHashMap<>();

    // Failures of calls a worker handed over, run by another thread: the batch that made them has
    // moved on, and the thread running them, such as Sable's physics step, must not fail for them.
    private final Consumer<Throwable> strayFailures;

    WorkerBatch(BooleanSupplier batching) {
        this(batching, failure -> LOGGER.error("tessellate: a call a region worker handed over "
            + "failed", failure));
    }

    WorkerBatch(BooleanSupplier batching, Consumer<Throwable> strayFailures) {
        this.batching = batching;
        this.strayFailures = strayFailures;
    }

    /**
     * Flushes each worker's buffer at the end of its region tasks, and lets workers hand their
     * batches over while a thread ahead waits for regions. Calls after the first do nothing.
     */
    public static void install() {
        if (!INSTALLED.compareAndSet(false, true)) {
            return;
        }
        RegionWorkers.onFlush(INSTANCE::flush);
        RegionWorkers.onMainThreadWait(INSTANCE::beginRegionWait, INSTANCE::endRegionWait);
    }

    /**
     * Queues {@code call} to run later on this thread under {@code lock}. Returns false if this
     * thread isn't a region worker or is already running its batch; the caller must then make the
     * call itself.
     */
    public static boolean defer(Object lock, Runnable call) {
        return INSTANCE.add(lock, call);
    }

    /**
     * On a worker, runs {@code call} now under {@code lock}, like a batch of its own. Returns false
     * without running it if this is no worker, if it is already running its batch, or if a thread
     * ahead may be waiting for this worker's region; the caller must then make the call itself.
     */
    public static boolean runUnder(Object lock, Runnable call) {
        return INSTANCE.under(lock, call);
    }

    /** Whether this thread is running its batch now, so that a thread going ahead waits for it. */
    public static boolean isRunning() {
        return INSTANCE.buffers.get().running;
    }

    /**
     * Runs {@code call} now under {@code lock} on a non-batching thread, pausing worker batches
     * after their current call until it finishes.
     */
    public static void runAhead(Object lock, Runnable call) {
        INSTANCE.ahead(lock, call);
    }

    /**
     * Call before taking {@code lock} for a long section that may wait for regions, such as a
     * physics step whose callbacks change blocks; then {@link #exitExclusive} after letting it go.
     * Until then workers hand their calls under any lock over instead of waiting for it. Entering
     * again inside such a section on the same lock first runs the calls handed over or postponed
     * so far.
     */
    public static void enterExclusive(Object lock) {
        INSTANCE.beginExclusive(lock);
    }

    /** Ends {@link #enterExclusive}, running the calls handed over for {@code lock} meanwhile. */
    public static void exitExclusive(Object lock) {
        INSTANCE.endExclusive(lock);
    }

    /**
     * If this thread holds {@code lock} through {@link #enterExclusive}, queues {@code call} to
     * run when it exits, and returns true.
     */
    public static boolean postponeIfExclusive(Object lock, Runnable call) {
        return INSTANCE.postpone(lock, call);
    }

    void ahead(Object lock, Runnable call) {
        // A batching thread must not count itself as ahead: if its call filled its own buffer,
        // the batch would wait for that call, which waits for the batch.
        if (this.batching.getAsBoolean()) {
            synchronized (lock) {
                call.run();
            }
            return;
        }
        Ahead state = this.aheadState.get();
        boolean outermost = state.depth == 0 && state.exclusive.isEmpty();
        try {
            this.goAhead(state, outermost, lock, call);
        } finally {
            if (outermost) {
                this.drainHandedOver(state);
            }
        }
    }

    private void goAhead(Ahead state, boolean outermost, Object lock, Runnable call) {
        state.depth++;
        this.goingAhead.incrementAndGet();
        try {
            if (outermost) {
                this.awaitAcquirers();
            }
            synchronized (lock) {
                this.report(this.runHandedOver(lock, null, false));
                call.run();
            }
        } finally {
            state.depth--;
            this.leaveAhead();
        }
    }

    private void report(Throwable failure) {
        if (failure != null) {
            this.strayFailures.accept(failure);
        }
    }

    /**
     * Runs what workers handed over while this thread was ahead, under each call's lock. Without
     * this a lock nobody batches under again, such as a quiet level's physics system, would keep
     * those calls indefinitely; a worker otherwise runs them first at its next flush under it.
     */
    private void drainHandedOver(Ahead state) {
        if (this.handedOver.isEmpty()) {
            return;
        }
        for (Object lock : this.handedOver.keySet()) {
            this.goAhead(state, true, lock, NOTHING);
        }
    }

    /**
     * After handing calls over: runs them itself once no thread is ahead, in case the thread that
     * was ahead drained before they arrived. Leaves them to a thread handing off again, which
     * drains when it steps back.
     */
    private Throwable reclaimHandedOver(Throwable failure) {
        for (Object lock : this.handedOver.keySet()) {
            if (!this.enter()) {
                return failure;
            }
            try {
                synchronized (lock) {
                    failure = this.runHandedOver(lock, failure, true);
                }
            } finally {
                this.acquiring.decrementAndGet();
            }
        }
        return failure;
    }

    void beginExclusive(Object lock) {
        Ahead state = this.aheadState.get();
        boolean outermost = state.depth == 0 && state.exclusive.isEmpty();
        boolean reentering = holdsExclusively(state, lock);
        state.exclusive.add(lock);
        this.goingAhead.incrementAndGet();
        this.handingOff.incrementAndGet();
        this.wakeParked();
        if (outermost) {
            this.awaitAcquirers();
        }
        if (reentering) {
            // A section inside one on the same lock, such as the physics step inside Sable's
            // tick, starts from everything handed over or postponed so far. No worker holds the
            // lock: the outer section waited for them and has kept them handing off since.
            synchronized (lock) {
                this.report(this.runHandedOver(lock, null, false));
            }
        }
    }

    void endExclusive(Object lock) {
        Ahead state = this.aheadState.get();
        try {
            // Still handing off, so a worker cannot be blocked on the lock if a call here waits
            // for a region.
            synchronized (lock) {
                this.report(this.runHandedOver(lock, null, false));
            }
        } finally {
            state.exclusive.remove(state.exclusive.size() - 1);
            this.handingOff.decrementAndGet();
            this.leaveAhead();
            if (state.depth == 0 && state.exclusive.isEmpty()) {
                this.drainHandedOver(state);
            }
        }
    }

    boolean postpone(Object lock, Runnable call) {
        if (this.batching.getAsBoolean()) {
            return false;
        }
        if (!holdsExclusively(this.aheadState.get(), lock)) {
            return false;
        }
        this.handOver(lock, call);
        return true;
    }

    private static boolean holdsExclusively(Ahead state, Object lock) {
        for (Object held : state.exclusive) {
            if (held == lock) {
                return true;
            }
        }
        return false;
    }

    // Called by the main thread before it waits for regions. While it is ahead it may hold a
    // lock a worker would wait for to flush, so workers hand over instead.
    boolean beginRegionWait() {
        if (this.aheadState.get().depth == 0) {
            return false;
        }
        this.handingOff.incrementAndGet();
        this.wakeParked();
        return true;
    }

    void endRegionWait() {
        this.handingOff.decrementAndGet();
    }

    boolean someoneAhead() {
        return this.goingAhead.get() > 0;
    }

    private void leaveAhead() {
        if (this.goingAhead.decrementAndGet() == 0) {
            this.wakeParked();
        }
    }

    private void wakeParked() {
        for (Thread waiting : this.parked) {
            LockSupport.unpark(waiting);
        }
    }

    // Workers that took a lock before seeing a thread ahead stop after their current call.
    private void awaitAcquirers() {
        for (int spins = 0; this.acquiring.get() > 0; spins++) {
            if (spins < 256) {
                Thread.onSpinWait();
            } else {
                Thread.yield();
            }
        }
    }

    /**
     * Lets a worker take a batch lock: true once nobody is ahead, with the worker counted in
     * {@link #acquiring} until it lets go; false if a thread ahead may be waiting for this
     * worker's region, so the worker must hand its calls over.
     */
    private boolean enter() {
        boolean interrupted = false;
        try {
            for (int spins = 0; ; spins++) {
                if (this.tryCountIn()) {
                    return true;
                }
                if (this.handingOff.get() > 0) {
                    return false;
                }
                // Spin, yield, then park. Not a timed park, which oversleeps by up to a timer
                // tick (~15 ms on Windows).
                if (spins < 128) {
                    Thread.onSpinWait();
                } else if (spins < 256) {
                    Thread.yield();
                } else {
                    interrupted |= this.parkWhileAhead();
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    // Checked before counting in, so waiting workers never hold up awaitAcquirers.
    private boolean tryCountIn() {
        if (this.goingAhead.get() != 0) {
            return false;
        }
        this.acquiring.incrementAndGet();
        if (this.goingAhead.get() == 0) {
            return true;
        }
        this.acquiring.decrementAndGet();
        return false;
    }

    // Parks until a thread ahead wakes this one; returns whether the wait cleared an interrupt.
    private boolean parkWhileAhead() {
        Thread self = Thread.currentThread();
        this.parked.add(self);
        try {
            // Checked after registering, so a wake-up cannot fall between the two.
            if (this.goingAhead.get() > 0 && this.handingOff.get() == 0) {
                LockSupport.park(this);
                // park() returns at once while the interrupt flag is set, which would make
                // enter a busy loop; enter restores the flag on the way out.
                return Thread.interrupted();
            }
            return false;
        } finally {
            this.parked.remove(self);
        }
    }

    private void handOver(Object lock, Runnable call) {
        // compute() so a queue being emptied and removed cannot swallow the call.
        this.handedOver.compute(lock, (key, queue) -> {
            Queue<Runnable> calls = queue != null ? queue : new ConcurrentLinkedQueue<>();
            calls.add(call);
            return calls;
        });
    }

    /**
     * Runs the calls handed over for {@code lock}, which the caller holds. With {@code yielding},
     * stops once a thread goes ahead; returns the first failure. Leaves the queue empty unless it
     * stopped early, which callers check with {@link #hasHandedOver}.
     */
    private Throwable runHandedOver(Object lock, Throwable failure, boolean yielding) {
        Queue<Runnable> calls = this.handedOver.get(lock);
        if (calls == null) {
            return failure;
        }
        Runnable call;
        while ((!yielding || this.goingAhead.get() == 0) && (call = calls.poll()) != null) {
            failure = runOne(call, failure);
        }
        this.handedOver.computeIfPresent(lock, (key, queue) -> queue.isEmpty() ? null : queue);
        return failure;
    }

    private boolean hasHandedOver(Object lock) {
        Queue<Runnable> calls = this.handedOver.get(lock);
        return calls != null && !calls.isEmpty();
    }

    boolean add(Object lock, Runnable call) {
        if (!this.batching.getAsBoolean()) {
            return false;
        }
        Buffer buffer = this.buffers.get();
        if (buffer.running) {
            return false;
        }
        buffer.add(lock, call);
        if (buffer.size == CAPACITY) {
            buffer.run();
        }
        return true;
    }

    boolean under(Object lock, Runnable call) {
        if (!this.batching.getAsBoolean()) {
            return false;
        }
        Buffer buffer = this.buffers.get();
        if (buffer.running || !this.enter()) {
            return false;
        }
        buffer.running = true;
        try {
            synchronized (lock) {
                call.run();
            }
        } finally {
            buffer.running = false;
            this.acquiring.decrementAndGet();
        }
        return true;
    }

    void flush() {
        Buffer buffer = this.buffers.get();
        if (buffer.size > 0) {
            buffer.run();
        }
    }

    /** Calls handed over and not yet run, for tests. */
    int handedOverCount() {
        int count = 0;
        for (Queue<Runnable> calls : this.handedOver.values()) {
            count += calls.size();
        }
        return count;
    }

    private static void rethrow(Throwable failure) {
        if (failure instanceof RuntimeException e) {
            throw e;
        }
        if (failure instanceof Error e) {
            throw e;
        }
        // A checked exception thrown sneakily.
        throw new IllegalStateException(failure);
    }

    // Errors too: an assert in the called code must not drop the calls queued after it.
    private static Throwable runOne(Runnable call, Throwable failure) {
        try {
            call.run();
        } catch (Throwable e) {
            return firstOf(failure, e);
        }
        return failure;
    }

    private static Throwable firstOf(Throwable failure, Throwable next) {
        if (failure == null) {
            return next;
        }
        if (next != null && failure != next) {
            // The JVM can rethrow one preallocated exception; self-suppression throws.
            failure.addSuppressed(next);
        }
        return failure;
    }

    private static final class Ahead {
        private int depth;
        private final List<Object> exclusive = new ArrayList<>(1);
    }

    private final class Buffer {
        private final Object[] locks = new Object[CAPACITY];
        private final Runnable[] calls = new Runnable[CAPACITY];
        private int size;
        private boolean running;

        void add(Object lock, Runnable call) {
            this.locks[this.size] = lock;
            this.calls[this.size] = call;
            this.size++;
        }

        // Runs every call even if one throws (each mirrors a change already made), then rethrows
        // the first failure.
        void run() {
            this.running = true;
            Throwable failure = null;
            int index = 0;
            try {
                while (index < this.size) {
                    Object lock = this.locks[index];
                    if (!WorkerBatch.this.enter()) {
                        for (; index < this.size; index++) {
                            WorkerBatch.this.handOver(this.locks[index], this.calls[index]);
                        }
                        failure = WorkerBatch.this.reclaimHandedOver(failure);
                        break;
                    }
                    try {
                        synchronized (lock) {
                            // Calls handed over earlier, this thread's among them, go first.
                            failure = WorkerBatch.this.runHandedOver(lock, failure, true);
                            if (WorkerBatch.this.hasHandedOver(lock)) {
                                continue;
                            }
                            do {
                                failure = runOne(this.calls[index], failure);
                                index++;
                            } while (index < this.size && this.locks[index] == lock
                                && !WorkerBatch.this.someoneAhead());
                        }
                    } finally {
                        WorkerBatch.this.acquiring.decrementAndGet();
                    }
                }
            } finally {
                Arrays.fill(this.locks, 0, this.size, null);
                Arrays.fill(this.calls, 0, this.size, null);
                this.size = 0;
                this.running = false;
            }
            if (failure != null) {
                rethrow(failure);
            }
        }
    }
}
