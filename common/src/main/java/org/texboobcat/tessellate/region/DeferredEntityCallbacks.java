package org.texboobcat.tessellate.region;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.LevelCallback;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Predicate;

// ServerLevel$EntityCallbacks writes level-global, non-thread-safe state (ChunkMap.entityMap,
// the player list, navigatingMobs, dragonParts, game-event listeners, the NeoForge event bus)
// every time an entity crosses a chunk section. Run concurrently, it corrupts fastutil maps and
// fails much later as an unrelated NPE in ChunkMap.tick. Workers therefore queue the callbacks and
// the main thread replays them, costing up to one tick of bookkeeping lag.
public final class DeferredEntityCallbacks {

    public enum Kind {
        CREATED,
        DESTROYED,
        TICKING_START,
        TICKING_END,
        TRACKING_START,
        TRACKING_END,
        SECTION_CHANGE
    }

    private record Deferred(Kind kind, Entity entity, String source) {
    }

    private final Queue<Deferred> pending = new ConcurrentLinkedQueue<>();

    private final Queue<Deferred> draining = new ArrayDeque<>();

    // Main thread only.
    private final ArrayDeque<Deferred> backlog = new ArrayDeque<>();
    private boolean drainInProgress;

    private final java.util.concurrent.atomic.LongAdder deferredCount =
        new java.util.concurrent.atomic.LongAdder();
    private final java.util.concurrent.atomic.AtomicInteger outstanding =
        new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.atomic.AtomicInteger peakOutstanding =
        new java.util.concurrent.atomic.AtomicInteger();

    private long replayedCount;

    // Entities with callbacks still queued, with how many. Entity keeps identity equality.
    private final java.util.concurrent.ConcurrentHashMap<Entity, Integer> queuedPerEntity =
        new java.util.concurrent.ConcurrentHashMap<>();

    public void defer(Kind kind, Entity entity) {
        int pending = this.outstanding.incrementAndGet();
        this.peakOutstanding.accumulateAndGet(pending, Math::max);
        String source = MainThreadBoundaries.currentSource();
        this.queuedPerEntity.merge(entity, 1, Integer::sum);
        this.pending.add(new Deferred(kind, entity, source));
        this.deferredCount.increment();
        MainThreadBoundaries.queued(MainThreadBoundaries.Boundary.ENTITY_LIFECYCLE, source);
    }

    // Main thread only.
    public boolean isEmpty() {
        return this.pending.isEmpty() && this.backlog.isEmpty();
    }

    // Main thread only. A direct callback must not overtake ones a worker queued for the same
    // entity: a lease can finish the worker's region and promote the entity's chunk (a direct
    // TICKING_START) before its queued TICKING_END replays, which would then stop it for good.
    // Replays themselves run inside the drain and are never queued again.
    public boolean mustQueueBehind(Entity entity) {
        return !this.drainInProgress && !isEmpty() && this.queuedPerEntity.containsKey(entity);
    }

    public long deferredCount() {
        return this.deferredCount.sum();
    }

    public long replayedCount() {
        return this.replayedCount;
    }

    public int pendingCount() {
        return this.outstanding.get();
    }

    public int peakPendingCount() {
        return this.peakOutstanding.get();
    }

    // Main thread only. Once a callback is held back, every later callback for the same entity
    // waits behind it: letting newer ones overtake (e.g. TICKING_END before TICKING_START) left
    // removed entities tracked by ChunkMap and still in the tick list.
    public void drain(LevelCallback<Entity> callbacks, Predicate<Entity> ready) {
        if (this.drainInProgress || isEmpty()) {
            return;
        }
        this.draining.addAll(this.backlog);
        this.backlog.clear();
        Deferred item;
        while ((item = this.pending.poll()) != null) {
            this.draining.add(item);
        }
        Set<Entity> held = null;
        this.drainInProgress = true;
        try {
            while ((item = this.draining.poll()) != null) {
                if ((held != null && held.contains(item.entity())) || !ready.test(item.entity())) {
                    if (held == null) {
                        held = Collections.newSetFromMap(new IdentityHashMap<>());
                    }
                    held.add(item.entity());
                    this.backlog.add(item);
                    continue;
                }
                replayCounted(callbacks, item);
            }
        } finally {
            // Normally empty; after a throwing callback, keep the rest in order for next time.
            this.backlog.addAll(this.draining);
            this.draining.clear();
            this.drainInProgress = false;
        }
    }

    private void replayCounted(LevelCallback<Entity> callbacks, Deferred item) {
        try {
            MainThreadBoundaries.replay(
                MainThreadBoundaries.Boundary.ENTITY_LIFECYCLE, item.source(),
                () -> PhaseStats.measure(PhaseStats.Phase.DEFERRED_COMMITS,
                    () -> this.replay(callbacks, item)));
            this.replayedCount++;
        } finally {
            this.outstanding.decrementAndGet();
            this.queuedPerEntity.computeIfPresent(item.entity(),
                (entity, count) -> count == 1 ? null : count - 1);
        }
    }

    private void replay(LevelCallback<Entity> callbacks, Deferred item) {
        switch (item.kind()) {
            case CREATED -> callbacks.onCreated(item.entity());
            case DESTROYED -> callbacks.onDestroyed(item.entity());
            case TICKING_START -> callbacks.onTickingStart(item.entity());
            case TICKING_END -> callbacks.onTickingEnd(item.entity());
            case TRACKING_START -> callbacks.onTrackingStart(item.entity());
            case TRACKING_END -> callbacks.onTrackingEnd(item.entity());
            case SECTION_CHANGE -> callbacks.onSectionChange(item.entity());
        }
    }
}
