package org.texboobcat.tessellate.region;

import javax.annotation.Nullable;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

// Who may touch a region: the main thread while it is idle, one worker while it runs.
//
// The main thread queues a region, and a worker starts it. When the main thread needs the region
// back, it lets it run until its stop time and then asks it to stop. The worker checks for that
// after every entity, block entity and so on, and the region goes on with the rest in its next
// turn. So a slow region holds up the main thread until its stop time and never for a whole tick
// of its own.
final class RegionGate {

    private enum State { IDLE, QUEUED, RUNNING }

    // The main thread sleeps until it is woken. This is only for a wake-up that got lost, and for
    // taking a region back that went to the back of the queue in the meantime.
    private static final long RECHECK_NANOS = 1_000_000L;
    // What a region from an earlier tick still gets. Its stop time may be far off, because a tick of
    // a sprint has no end.
    private static final long LATE_NANOS = 50_000_000L;
    // Regions the main thread needed in the last second will be needed this tick as well.
    private static final long NEEDED_TICKS = 20L;

    static final TickClock CLOCK = new TickClock();

    private static final Set<RegionGate> IN_FLIGHT = ConcurrentHashMap.newKeySet();

    private final AtomicReference<State> state = new AtomicReference<>(State.IDLE);
    private volatile boolean stopRequested;
    private volatile long stopAt;
    private volatile long queuedTick;
    private volatile Thread waiter;
    // What its worker waits for in RegionPause.
    @Nullable
    private volatile Object pausedFor;
    // What its worker waits for the main thread to do.
    @Nullable
    private volatile MainThreadCalls.Request asked;
    // Its worker, while the region runs.
    @Nullable
    private volatile Thread worker;
    // The lock its worker waits for.
    @Nullable
    private volatile TickLock lockedBy;
    // Set before the region is queued, and read by its worker.
    private boolean urgent;
    private final AtomicBoolean hasTask = new AtomicBoolean();
    private boolean everNeeded;
    private long neededTick;
    private long lastRunTick = -1L;

    boolean isInFlight() {
        return this.state.get() != State.IDLE;
    }

    // Main thread: whether a worker may touch the region now. See RegionPause and
    // MainThreadCalls.
    boolean isBusy() {
        TickLock lock = this.lockedBy;
        return isInFlight() && !waitsForMainThread() && !(lock != null && lock.ownerWaits());
    }

    // Main thread: whether its worker stays where it is until the main thread is done with what it
    // is at.
    boolean waitsForMainThread() {
        return RegionPause.isNow(this.pausedFor)
            || MainThreadCalls.isHeld() && waitsForAnswer();
    }

    private boolean waitsForAnswer() {
        MainThreadCalls.Request request = this.asked;
        return request != null && request.isOpen();
    }

    // The worker, and null at the end of the run.
    void runsOn(@Nullable Thread thread) {
        this.worker = thread;
    }

    boolean isAtWork() {
        return TickLock.isAtWork(this.worker);
    }

    // The worker.
    void waitFor(@Nullable MainThreadCalls.Request request) {
        this.asked = request;
    }

    // The worker.
    void waitFor(@Nullable TickLock lock) {
        this.lockedBy = lock;
    }

    // The worker, under the lock of RegionPause.
    void pauseFor(@Nullable Object section) {
        this.pausedFor = section;
        Thread waiting = this.waiter;
        if (section != null && waiting != null) {
            LockSupport.unpark(waiting);
        }
    }

    boolean stopRequested() {
        return this.stopRequested;
    }

    // Takes the region without a worker, until release().
    boolean tryClaim() {
        return take(State.RUNNING, System.nanoTime());
    }

    boolean tryQueue(long stopTime) {
        return take(State.QUEUED, stopTime);
    }

    private boolean take(State taken, long stopTime) {
        if (isInFlight()) {
            return false;
        }
        this.stopRequested = false;
        this.stopAt = stopTime;
        this.queuedTick = CLOCK.tick();
        this.urgent = neededLately();
        if (!this.state.compareAndSet(State.IDLE, taken)) {
            return false;
        }
        IN_FLIGHT.add(this);
        return true;
    }

    // Whether the pool needs a task for this region, once it is queued. After the main thread took
    // a region back, its old task may still wait in the pool, and runs the region just as well.
    boolean needsTask() {
        return this.hasTask.compareAndSet(false, true);
    }

    // Whether the main thread will wait for the region in this turn, while others have the whole
    // tick. It goes ahead of them, also when it goes on after making room.
    boolean isUrgent() {
        return this.urgent;
    }

    // For a region whose task the pool refused.
    void cancel() {
        this.hasTask.set(false);
        requestStop();
    }

    // Called by the region's task. False if the main thread has taken the region back.
    boolean tryStart() {
        this.hasTask.set(false);
        if (!this.state.compareAndSet(State.QUEUED, State.RUNNING)) {
            return false;
        }
        this.lastRunTick = this.queuedTick;
        return true;
    }

    // The latest turn that got a worker, -1 if none did. Main thread, while the region is idle.
    long lastRunTick() {
        return this.lastRunTick;
    }

    // For a run that makes room for other regions: still in flight, for any worker to go on with.
    boolean tryRequeue() {
        return !this.stopRequested && this.state.compareAndSet(State.RUNNING, State.QUEUED);
    }

    void release() {
        IN_FLIGHT.remove(this);
        this.state.set(State.IDLE);
        Thread waiting = this.waiter;
        if (waiting != null) {
            LockSupport.unpark(waiting);
        }
    }

    // A queued region is idle again right away.
    void requestStop() {
        this.stopRequested = true;
        if (this.state.compareAndSet(State.QUEUED, State.IDLE)) {
            IN_FLIGHT.remove(this);
        }
    }

    void awaitIdle() {
        this.everNeeded = true;
        this.neededTick = CLOCK.tick();
        awaitIdle(false);
    }

    // For work that needs all regions of a level. That says nothing about the next ticks.
    void awaitIdleWithOthers() {
        awaitIdle(true);
    }

    // A new session must not wait for a region that got stuck in the last one.
    static void forgetAll() {
        IN_FLIGHT.clear();
    }

    // For work that needs every region idle.
    static void awaitAll() {
        IN_FLIGHT.forEach(RegionGate::awaitIdleWithOthers);
    }

    // Spins before parking: the region is usually idle or microseconds from finishing, and parking
    // would cost more than the wait.
    private void awaitIdle(boolean needsAll) {
        for (int spin = 0; spin < 256; spin++) {
            if (!isBusy()) {
                return;
            }
            Thread.onSpinWait();
        }
        while (isBusy()) {
            RegionWorkers.blockForRegions(() -> park(needsAll));
            MainThreadCalls.serve();
        }
    }

    private void park(boolean needsAll) {
        long from = System.nanoTime();
        long tick = this.queuedTick;
        long stopTime = tick == CLOCK.tick() || this.stopAt - from <= LATE_NANOS
            ? this.stopAt
            : from + LATE_NANOS;
        this.waiter = Thread.currentThread();
        try {
            while (isBusy() && !MainThreadCalls.canServe()) {
                long left = stopTime - System.nanoTime();
                if (left <= 0L) {
                    stopOverdue(needsAll);
                    requestStop();
                }
                if (isBusy()) {
                    LockSupport.parkNanos(this,
                        left > 0L ? Math.min(left, RECHECK_NANOS) : RECHECK_NANOS);
                }
            }
        } finally {
            this.waiter = null;
        }
        CLOCK.waited(tick, from, System.nanoTime(), stopTime);
    }

    // Stops the regions the main thread will need next along with this one. Asked one by one, each
    // would run on until its turn, and the time to stop would add up.
    private static void stopOverdue(boolean needsAll) {
        long now = System.nanoTime();
        for (RegionGate gate : IN_FLIGHT) {
            if (gate.stopAt - now <= 0L && (needsAll || gate.neededLately())) {
                gate.requestStop();
            }
        }
    }

    // Main thread only.
    private boolean neededLately() {
        return this.everNeeded && CLOCK.tick() - this.neededTick <= NEEDED_TICKS;
    }
}
