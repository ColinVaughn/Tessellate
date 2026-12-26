package org.texboobcat.tessellate.region;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * A lock that lets one region at a time do something. Its owner keeps it while it waits for the main
 * thread. The regions that wait for the lock then cannot go on either, so they count as idle too. If
 * the main thread waited for one of them, nobody would go on.
 */
final class TickLock {

    // What the threads that wait for a lock of this kind wait for.
    private static final Map<Long, TickLock> WAITING = new ConcurrentHashMap<>();
    // More than there are locks to wait for in a row.
    private static final int MANY_LOCKS = 16;

    private final ReentrantLock lock = new ReentrantLock();
    // Null while a thread without a region of its own has the lock.
    @Nullable
    private volatile RegionGate owner;
    @Nullable
    private volatile Thread holder;

    void run(Runnable work) {
        if (!this.lock.tryLock()) {
            lock();
        }
        RegionGate before = this.owner;
        Thread holderBefore = this.holder;
        this.owner = RegionWorkers.runningGate();
        this.holder = Thread.currentThread();
        try {
            work.run();
        } finally {
            this.owner = before;
            this.holder = holderBefore;
            this.lock.unlock();
        }
    }

    private void lock() {
        long self = Thread.currentThread().threadId();
        if (!RegionWorkers.isWorkerThread()) {
            WAITING.put(self, this);
            try {
                this.lock.lock();
            } finally {
                WAITING.remove(self);
            }
            return;
        }
        RegionWorkers.Batch batch = RegionWorkers.runningBatch();
        RegionGate gate = RegionWorkers.runningGate();
        // The main thread may change what this region has in its batch still.
        RegionWorkers.flushNow();
        WAITING.put(self, this);
        if (gate != null) {
            gate.waitFor(this);
        }
        try {
            if (batch != null) {
                batch.lock(this.lock);
            } else {
                this.lock.lock();
            }
        } finally {
            if (gate != null) {
                gate.waitFor((TickLock) null);
            }
            WAITING.remove(self);
        }
    }

    // Main thread: whether the owner cannot go on, and so cannot give the lock back, before the main
    // thread is done with what it is at.
    boolean ownerWaits() {
        RegionGate current = this.owner;
        return current != null && current.waitsForMainThread();
    }

    static boolean isWaiting(long threadId) {
        return WAITING.containsKey(threadId);
    }

    // Whether the thread gets on, or the one that has the lock it waits for. One that waits for the
    // main thread does not, though it wakes up to look around.
    static boolean isAtWork(@Nullable Thread thread) {
        Thread current = thread;
        for (int i = 0; current != null && i < MANY_LOCKS; i++) {
            if (MainThreadCalls.isAsking(current)) {
                return false;
            }
            TickLock lock = WAITING.get(current.threadId());
            if (lock == null) {
                return current.getState() == Thread.State.RUNNABLE;
            }
            current = lock.holder;
        }
        return false;
    }
}
