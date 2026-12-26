package org.texboobcat.tessellate.region;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BooleanSupplier;
import javax.annotation.Nullable;

// Replays worker writes to level-global state on the main thread. Global compatibility tasks wait
// for all region work; region-scoped tasks wait only for their owner.
public final class DeferredMainThreadWork {

    private record Deferred(MainThreadBoundaries.Boundary boundary, String levelKey,
                            int regionId, String source, Runnable work, boolean global,
                            @Nullable BooleanSupplier condition) {
        boolean ready() {
            return (!this.global || !RegionWorkers.anyTaskInFlight())
                && (this.condition == null || this.condition.getAsBoolean())
                && (this.levelKey == null || RegionTracker.regionIdle(this.levelKey, this.regionId));
        }
    }

    private static final Queue<Deferred> PENDING = new ConcurrentLinkedQueue<>();

    // Main thread only.
    private static final ArrayDeque<Deferred> BACKLOG = new ArrayDeque<>();
    private static boolean draining;

    private static final java.util.concurrent.atomic.LongAdder DEFERRED =
        new java.util.concurrent.atomic.LongAdder();
    private static final java.util.concurrent.atomic.AtomicInteger OUTSTANDING =
        new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicInteger PEAK_OUTSTANDING =
        new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicInteger GLOBAL_OUTSTANDING =
        new java.util.concurrent.atomic.AtomicInteger();

    private static long replayed;

    private DeferredMainThreadWork() {
    }

    public static void defer(Runnable work) {
        defer(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES, work);
    }

    public static void defer(MainThreadBoundaries.Boundary boundary, Runnable work) {
        defer(boundary, work, false);
    }

    public static void deferGlobal(MainThreadBoundaries.Boundary boundary, Runnable work) {
        defer(boundary, work, true);
    }

    private static void defer(MainThreadBoundaries.Boundary boundary, Runnable work,
                              boolean global) {
        org.texboobcat.tessellate.guard.RegionThreadContext.Binding binding =
            org.texboobcat.tessellate.guard.RegionThreadContext.currentBinding();
        String levelKey = binding == null ? null : binding.levelKey();
        int regionId = binding == null ? -1 : binding.region().id();
        enqueue(boundary, levelKey, regionId,
            binding == null ? "global/main" : binding.source(), work, global, null);
    }

    // Waits for the source region and for whatever condition says the target is safe, instead of
    // for every region: e.g. only the regions around a deferred block update.
    public static void deferWhen(MainThreadBoundaries.Boundary boundary, BooleanSupplier condition,
                                 Runnable work) {
        deferWhen(boundary, null, condition, work);
    }

    // lane gives the items their own replay order within the source region, so one held back by
    // its condition does not also hold back the region's unrelated deferred work.
    public static void deferWhen(MainThreadBoundaries.Boundary boundary, @Nullable String lane,
                                 BooleanSupplier condition, Runnable work) {
        org.texboobcat.tessellate.guard.RegionThreadContext.Binding binding =
            org.texboobcat.tessellate.guard.RegionThreadContext.currentBinding();
        String levelKey = binding == null ? null : binding.levelKey();
        int regionId = binding == null ? -1 : binding.region().id();
        String source = binding == null ? "global/main" : binding.source();
        enqueue(boundary, levelKey, regionId, lane == null ? source : source + "#" + lane, work,
            false, condition);
    }

    // For an entity or block entity a region made. It has to be in the region's next pass, also while
    // a block update from the same region waits for another one.
    public static void deferNew(MainThreadBoundaries.Boundary boundary, Runnable work) {
        deferWhen(boundary, "new", () -> true, work);
    }

    public static void deferForRegion(String levelKey, int regionId, Runnable work) {
        deferForRegion(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
            levelKey, regionId, work);
    }

    public static void deferForRegion(MainThreadBoundaries.Boundary boundary, String levelKey,
                                      int regionId, Runnable work) {
        enqueue(boundary, levelKey, regionId,
            MainThreadBoundaries.source(levelKey, regionId), work, false, null);
    }

    private static void enqueue(MainThreadBoundaries.Boundary boundary, String levelKey,
                                int regionId, String source, Runnable work, boolean global,
                                @Nullable BooleanSupplier condition) {
        if (RegionWorkers.isRetiredWorker()) {
            // Its session is gone; replaying it would touch the next world.
            return;
        }
        int outstanding = OUTSTANDING.incrementAndGet();
        PEAK_OUTSTANDING.accumulateAndGet(outstanding, Math::max);
        PENDING.add(new Deferred(boundary, levelKey, regionId, source, work, global, condition));
        if (global) {
            GLOBAL_OUTSTANDING.incrementAndGet();
        }
        DEFERRED.increment();
        MainThreadBoundaries.queued(boundary, source);
    }

    static boolean needsAllRegions() {
        return GLOBAL_OUTSTANDING.get() > 0;
    }

    public static long deferredCount() {
        return DEFERRED.sum();
    }

    public static long replayedCount() {
        return replayed;
    }

    public static int pendingCount() {
        return OUTSTANDING.get();
    }

    public static int peakPendingCount() {
        return PEAK_OUTSTANDING.get();
    }

    // Main thread only. Once an item is held back, every later item from the same source waits
    // behind it, so one region's work never replays out of order.
    public static void drain() {
        // A replayed item can reach a nested drain (a command runs quiesceAndDrain), which would
        // let newer items overtake the ones the outer pass still holds.
        if (draining || (PENDING.isEmpty() && BACKLOG.isEmpty())) {
            return;
        }
        if (GLOBAL_OUTSTANDING.get() > 0 && !RegionWorkers.isWorkerThread()
            && RegionWorkers.anyTaskInFlight()) {
            RegionWorkers.awaitIdle();
        }
        Queue<Deferred> batch = takeBatch();
        draining = true;
        try {
            replayInOrder(batch);
        } finally {
            // Normally empty; after a throwing replay, keeps the rest in order for the next drain.
            BACKLOG.addAll(batch);
            draining = false;
        }
    }

    private static Queue<Deferred> takeBatch() {
        Queue<Deferred> batch = new ArrayDeque<>(BACKLOG);
        BACKLOG.clear();
        Deferred item;
        while ((item = PENDING.poll()) != null) {
            batch.add(item);
        }
        return batch;
    }

    private static void replayInOrder(Queue<Deferred> batch) {
        Set<String> held = new HashSet<>();
        Deferred item;
        while ((item = batch.poll()) != null) {
            if (held.contains(item.source()) || !item.ready()) {
                held.add(item.source());
                BACKLOG.add(item);
                continue;
            }
            replay(item);
        }
    }

    private static void replay(Deferred item) {
        try {
            MainThreadBoundaries.replay(item.boundary(), item.source(),
                () -> PhaseStats.measure(PhaseStats.Phase.DEFERRED_COMMITS, item.work()));
            replayed++;
        } finally {
            OUTSTANDING.decrementAndGet();
            if (item.global()) {
                GLOBAL_OUTSTANDING.decrementAndGet();
            }
        }
    }

    public static void reset() {
        PENDING.clear();
        BACKLOG.clear();
        draining = false;
        DEFERRED.reset();
        replayed = 0;
        OUTSTANDING.set(0);
        PEAK_OUTSTANDING.set(0);
        GLOBAL_OUTSTANDING.set(0);
    }
}
