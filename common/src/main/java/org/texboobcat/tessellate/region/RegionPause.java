package org.texboobcat.tessellate.region;

import javax.annotation.Nullable;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * Lets a region's worker sit out a section of the main thread in the middle of its work.
 *
 * Some calls of a worker must not overlap such a section, and cannot be put off either, as their
 * result is needed at once. If the worker waited for the end of the section while the main thread
 * waits for the worker's region in it, neither would go on. So a region whose worker waits here
 * counts as idle to the main thread until the section ends: the worker touches nothing meanwhile,
 * and gives back the locks it holds through {@link #holding}.
 */
public final class RegionPause {

    // What the section is about, and whether the main thread waits for all regions of that instead.
    private record Section(Object key, boolean closed) {

        // Without identity, the gate could take a later section for the one its worker waits for.
        @Override
        public boolean equals(Object other) {
            return this == other;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(this);
        }
    }

    private static final Object LOCK = new Object();
    // Null outside of one. Written under the lock.
    @Nullable
    private static volatile Section section;
    private static final ThreadLocal<Held> HELD = new ThreadLocal<>();

    // The locks a thread holds through holding(), the latest first.
    private record Held(ReentrantLock lock, @Nullable Held outer) {
    }

    private RegionPause() {
    }

    /**
     * Main thread: begins a section that workers wait for in {@link #await}, except for this key if
     * {@code closed} says that it is one to wait for all its regions for instead. Returns whether it
     * is not. Whoever makes {@code closed} true for a key does so before it calls {@code await}, so
     * either it waits there or the main thread knows.
     */
    public static boolean begin(Object key, Predicate<Object> closed) {
        synchronized (LOCK) {
            section = new Section(key, closed.test(key));
            return !section.closed();
        }
    }

    /** Main thread: ends the section, if there is one. */
    public static void end() {
        if (section != null) {
            synchronized (LOCK) {
                section = null;
                LOCK.notifyAll();
            }
        }
    }

    /** On a worker, waits until no section about {@code key} runs. */
    public static void await(Object key) {
        await(key, false);
    }

    /**
     * On a worker, waits until no section runs that is about {@code key} or anything else. Returns
     * whether there was one.
     */
    public static boolean awaitAny(Object key) {
        return await(key, true);
    }

    private static boolean await(Object key, boolean any) {
        if (!RegionWorkers.isWorkerThread()) {
            return false;
        }
        synchronized (LOCK) {
            if (!concerns(section, key, any)) {
                return false;
            }
        }
        // The main thread may change what this region has in its batch still.
        RegionWorkers.flushNow();
        return withoutHeldLocks(() -> awaitEnd(key, any));
    }

    private static boolean awaitEnd(Object key, boolean any) {
        boolean interrupted = false;
        // The lock, not the volatile read, orders this with begin().
        synchronized (LOCK) {
            if (!concerns(section, key, any)) {
                return true;
            }
            RegionGate gate = RegionWorkers.runningGate();
            while (concerns(section, key, any)) {
                if (gate != null) {
                    gate.pauseFor(section);
                }
                try {
                    LOCK.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (gate != null) {
                gate.pauseFor(null);
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        return true;
    }

    /** Runs {@code wait} without the locks that this thread holds through {@link #holding}. */
    static boolean withoutHeldLocks(BooleanSupplier wait) {
        Held held = HELD.get();
        if (held == null) {
            return wait.getAsBoolean();
        }
        HELD.set(null);
        try {
            return without(held, wait);
        } finally {
            HELD.set(held);
        }
    }

    // Takes them again in the order they were taken in.
    private static boolean without(@Nullable Held held, BooleanSupplier wait) {
        if (held == null) {
            return wait.getAsBoolean();
        }
        held.lock().unlock();
        try {
            return without(held.outer(), wait);
        } finally {
            held.lock().lock();
        }
    }

    private static boolean concerns(@Nullable Section section, Object key, boolean any) {
        return section != null && (section.key() == key ? !section.closed() : any);
    }

    /** Runs {@code work} under {@code lock}, which it gives back while it waits here. */
    static void holding(ReentrantLock lock, Runnable work) {
        Held before = HELD.get();
        lock.lock();
        HELD.set(new Held(lock, before));
        try {
            work.run();
        } finally {
            HELD.set(before);
            lock.unlock();
        }
    }

    // Main thread. The region of a worker that waits stays idle while this is its section.
    static boolean isNow(@Nullable Object waitedFor) {
        return waitedFor != null && waitedFor == section;
    }

    static boolean isRunning() {
        return section != null;
    }
}
