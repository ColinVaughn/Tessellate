package org.texboobcat.tessellate.compat.ae2;

import org.texboobcat.tessellate.region.MainThreadCalls;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Serializes access to a network's energy storages. A storage can change its block when it fills
 * up, which makes the main thread wait for that block's region. If the region were waiting for this
 * lock, both would deadlock, so workers only wait briefly before handing the work to the main
 * thread. The main thread answers no worker calls while it holds the lock, as they could change the
 * storages it is iterating.
 */
public final class EnergyLock {

    private static final long WAIT_MILLIS = 50L;
    private static final ThreadLocal<int[]> HELD = ThreadLocal.withInitial(() -> new int[1]);

    private final ReentrantLock lock = new ReentrantLock();

    /** Runs {@code otherwise} on a worker that gets neither the lock nor an answer in time. */
    public <T> T call(Supplier<T> work, Supplier<T> otherwise) {
        if (!lock()) {
            // Never wait while holding another EnergyLock: the main thread could need it.
            return isHeld() ? otherwise.get()
                : MainThreadCalls.onMainThread(() -> call(work, otherwise), otherwise);
        }
        int[] held = HELD.get();
        held[0]++;
        try {
            return MainThreadCalls.undisturbed(work);
        } finally {
            held[0]--;
            this.lock.unlock();
        }
    }

    public static boolean isHeld() {
        return HELD.get()[0] > 0;
    }

    private boolean lock() {
        if (this.lock.tryLock()) {
            return true;
        }
        if (!RegionWorkers.isWorkerThread()) {
            this.lock.lock();
            return true;
        }
        try {
            return this.lock.tryLock(WAIT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
