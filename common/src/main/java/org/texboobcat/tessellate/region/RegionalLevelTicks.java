package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.SavedTick;
import net.minecraft.world.ticks.ScheduledTick;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.guard.RegionThreadContext;
import org.texboobcat.tessellate.mixin.accessor.LevelChunkTicksAccessor;
import org.texboobcat.tessellate.mixin.accessor.LevelTicksAccessor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.LongSummaryStatistics;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.function.LongPredicate;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Routes each chunk's ordinary vanilla tick container to its current region scheduler. */
public final class RegionalLevelTicks<T> extends LevelTicks<T> {

    /** Lets the existing LevelTicks mixin distinguish safe owner-local child calls. */
    public interface WorkerOwned {
    }

    private static final int UNOWNED = -1;
    private static final long NEVER = Long.MIN_VALUE;

    private record OwnedContainer<T>(LevelChunkTicks<T> container, ChildLevelTicks<T> ticks,
                                     int regionId) {
    }

    // Chunks that change from one owner to another at the same time.
    private record Move<T>(ChildLevelTicks<T> source, ChildLevelTicks<T> target) {
    }

    private static final class ChildLevelTicks<T> extends LevelTicks<T> implements WorkerOwned {
        private final ReentrantLock lock = new ReentrantLock();
        private final LongPredicate tickCheck;
        // Chunks without a region tick on the main thread, so they never fall behind.
        private final boolean ofRegion;
        // The game time of the latest tick.
        private long lastTick = NEVER;
        // The time of that tick on the region's own clock, which the scheduled ticks here go by. It
        // goes on by one in every tick of the region, however many game ticks that took. A repeater
        // then takes as many ticks of its region as ever, and stays in step with the pistons and
        // hoppers there. By the game time a slow region would run several game ticks of repeaters
        // at once: pulses would get lost, and pistons drop their blocks.
        private long clock = NEVER;
        private boolean runningRest;
        // Whether the latest tick() got to the end of the ticks that were due.
        private boolean finished = true;

        private ChildLevelTicks(LongPredicate tickCheck, Supplier<ProfilerFiller> profiler,
                                boolean ofRegion) {
            super(tickCheck, profiler);
            this.tickCheck = tickCheck;
            this.ofRegion = ofRegion;
        }

        // Also right if the game time was set back.
        private void advanceClock(long gameTime) {
            if (gameTime != this.lastTick) {
                this.clock = this.ofRegion && this.lastTick != NEVER ? this.clock + 1L : gameTime;
                this.lastTick = gameTime;
            }
        }

        // For a tick that was given its delay at this game time.
        private ScheduledTick<T> inRegionTime(ScheduledTick<T> tick, long now) {
            return at(tick, tick.triggerTick() - now + start(now));
        }

        // Undoes inRegionTime, for a tick that is going to be scheduled again.
        private ScheduledTick<T> inGameTime(ScheduledTick<T> tick, long now) {
            return at(tick, tick.triggerTick() - start(now) + now);
        }

        // What a delay given at this game time counts from: the region's latest tick, or the next one
        // if the time has gone on since. What is left of a tick still belongs to it.
        private long start(long now) {
            if (!this.ofRegion || this.lastTick == NEVER) {
                return now;
            }
            return this.runningRest || this.lastTick >= now ? this.clock : this.clock + 1L;
        }

        // The time of the latest tick here. Only the overworld moves the game time on, so for chunks
        // without a region in other dimensions that may be one ago as well.
        private long clock(long now) {
            if (this.lastTick == NEVER) {
                return now;
            }
            return this.ofRegion ? this.clock : Math.max(this.clock, now - 1L);
        }

        // A chunk that comes from another region, or from none. What is left of its delays stays.
        private void takeOver(ChunkPos pos, LevelChunkTicks<T> chunk, ChildLevelTicks<T> source,
                              long now) {
            if (this.ofRegion && this.lastTick == NEVER) {
                this.clock = source.clock(now);
                this.lastTick = source.ofRegion && source.lastTick != NEVER
                    ? source.lastTick : this.clock;
            }
            source.removeContainer(pos);
            postpone(chunk, clock(now) - source.clock(now));
            addContainer(pos, chunk);
        }

        // What was due in those chunks runs first here.
        private void takeOverDue(LongSet chunks, ChildLevelTicks<T> source, long now) {
            List<ScheduledTick<T>> due = source.takeDue(chunks);
            if (!due.isEmpty()) {
                long difference = clock(now) - source.clock(now);
                due.forEach(tick -> accessor().tessellate$toRunThisTick()
                    .add(at(tick, tick.triggerTick() + difference)));
                accessor().tessellate$toRunThisTickSet().clear();
            }
        }

        // For a chunk that leaves the level. Some mods save it only then, by the game time.
        private void giveUp(ChunkPos pos, LevelChunkTicks<T> chunk, long now) {
            removeContainer(pos);
            add(chunk, takeDue(LongSets.singleton(pos.toLong())), this.clock);
            if (now != NEVER) {
                postpone(chunk, now - clock(now));
            }
        }

        private List<ScheduledTick<T>> takeDue(LongSet chunks) {
            Queue<ScheduledTick<T>> due = accessor().tessellate$toRunThisTick();
            List<ScheduledTick<T>> taken = new ArrayList<>();
            due.removeIf(tick -> chunks.contains(ChunkPos.asLong(tick.pos())) && taken.add(tick));
            // Vanilla makes it again from the queue when it is asked for.
            accessor().tessellate$toRunThisTickSet().clear();
            return taken;
        }

        private List<ScheduledTick<T>> dueIn(long chunkPos) {
            return accessor().tessellate$toRunThisTick().stream()
                .filter(tick -> ChunkPos.asLong(tick.pos()) == chunkPos).toList();
        }

        @SuppressWarnings("unchecked")
        private LevelTicksAccessor<T> accessor() {
            return (LevelTicksAccessor<T>) (Object) this;
        }

        private static <T> void postpone(LevelChunkTicks<T> chunk, long by) {
            if (by == 0L || chunk.peek() == null) {
                return;
            }
            // Not with removeIf: Lithium's asks about ticks that have run as well, which are null.
            List<ScheduledTick<T>> ticks = new ArrayList<>(chunk.count());
            while (chunk.peek() != null) {
                ScheduledTick<T> tick = chunk.poll();
                ticks.add(at(tick, tick.triggerTick() + by));
            }
            add(chunk, ticks, ticks.getFirst().triggerTick());
        }

        // The chunk itself refuses a second tick for the same block. There are two if one was due when
        // the region had to stop, and the block has asked for another one since. Vanilla has a way to
        // add it when it loads a chunk.
        @SuppressWarnings("unchecked")
        private static <T> void add(LevelChunkTicks<T> chunk, List<ScheduledTick<T>> ticks,
                                    long time) {
            List<SavedTick<T>> second = new ArrayList<>();
            for (ScheduledTick<T> tick : ticks) {
                if (chunk.hasScheduledTick(tick.pos(), tick.type())) {
                    second.add(new SavedTick<>(tick.type(), tick.pos(),
                        (int) (tick.triggerTick() - time), tick.priority()));
                } else {
                    chunk.schedule(tick);
                }
            }
            LevelChunkTicksAccessor<T> loaded = (LevelChunkTicksAccessor<T>) chunk;
            if (!second.isEmpty() && loaded.tessellate$pendingTicks() == null) {
                loaded.tessellate$setPendingTicks(second);
                chunk.unpack(time);
            }
        }

        // Vanilla takes all due ticks out of the chunks and runs them. If the region has to stop in
        // between, the rest stays in vanilla's queue, and running it is what this does next time. So
        // to the blocks it looks the same as the middle of a tick in vanilla.
        @Override
        public void tick(long gameTime, int maxAllowedTicks, BiConsumer<BlockPos, T> ticker) {
            Queue<ScheduledTick<T>> due = accessor().tessellate$toRunThisTick();
            this.finished = false;
            if (!due.isEmpty()) {
                runRest(due, ticker);
                boolean sameTick = gameTime == this.lastTick;
                if (!due.isEmpty() || !sameTick && RegionWorkers.shouldStop()) {
                    return;
                }
                if (sameTick) {
                    this.finished = true;
                    return;
                }
            }
            advanceClock(gameTime);
            List<ScheduledTick<T>> rest = new ArrayList<>();
            super.tick(this.clock, maxAllowedTicks, (pos, type) -> {
                ticker.accept(pos, type);
                if (RegionWorkers.shouldStop()) {
                    rest.addAll(due);
                    due.clear();
                }
            });
            due.addAll(rest);
            this.finished = rest.isEmpty();
        }

        private void runRest(Queue<ScheduledTick<T>> due, BiConsumer<BlockPos, T> ticker) {
            Set<ScheduledTick<?>> dueSet = accessor().tessellate$toRunThisTickSet();
            this.runningRest = true;
            try {
                boolean stop = false;
                while (!due.isEmpty() && !stop) {
                    ScheduledTick<T> tick = due.poll();
                    dueSet.remove(tick);
                    if (this.tickCheck.test(ChunkPos.asLong(tick.pos()))) {
                        ticker.accept(tick.pos(), tick.type());
                        stop = RegionWorkers.shouldStop();
                    } else {
                        putBack(tick);
                    }
                }
            } finally {
                this.runningRest = false;
            }
        }

        // The chunk has stopped ticking since. In vanilla such ticks wait there as well.
        private void putBack(ScheduledTick<T> tick) {
            LevelChunkTicks<T> chunk =
                accessor().tessellate$allContainers().get(ChunkPos.asLong(tick.pos()));
            if (chunk != null) {
                add(chunk, List.of(tick), this.clock);
            }
        }
    }

    private final LongPredicate tickCheck;
    private final Supplier<ProfilerFiller> profiler;
    private final Supplier<LevelRegionIndex> levelIndex;
    private final PhaseStats.Phase phase;
    private final ChildLevelTicks<T> unowned;
    private final Map<Integer, ChildLevelTicks<T>> regions = new ConcurrentHashMap<>();
    private final Map<Long, OwnedContainer<T>> containers = new ConcurrentHashMap<>();
    private volatile LevelRegionIndex index;
    private volatile boolean regionalRouting = Config.scopedScheduledTicks;
    private boolean containersChanged = true;
    private long topologyVersion = Long.MIN_VALUE;

    public RegionalLevelTicks(LongPredicate tickCheck, Supplier<ProfilerFiller> profiler,
                              Supplier<LevelRegionIndex> levelIndex, PhaseStats.Phase phase) {
        // The superclass remains empty. Every public operation below routes to a vanilla child.
        super(tickCheck, profiler);
        this.tickCheck = tickCheck;
        this.profiler = profiler;
        this.levelIndex = levelIndex;
        this.phase = phase;
        this.unowned = new ChildLevelTicks<>(tickCheck, profiler, false);
    }

    @Override
    public void addContainer(ChunkPos chunkPos, LevelChunkTicks<T> chunkTicks) {
        long key = chunkPos.toLong();
        OwnedContainer<T> previous = this.containers.remove(key);
        if (previous != null) {
            giveUp(chunkPos, previous);
        }
        locked(this.unowned, () -> this.unowned.addContainer(chunkPos, chunkTicks));
        this.containers.put(key, new OwnedContainer<>(chunkTicks, this.unowned, UNOWNED));
        this.containersChanged = true;
    }

    @Override
    public void removeContainer(ChunkPos chunkPos) {
        OwnedContainer<T> owned = this.containers.remove(chunkPos.toLong());
        if (owned != null) {
            giveUp(chunkPos, owned);
            this.containersChanged = true;
        }
    }

    private void giveUp(ChunkPos chunkPos, OwnedContainer<T> owned) {
        locked(owned.ticks(), () -> owned.ticks().giveUp(chunkPos, owned.container(), now()));
    }

    @Override
    public void schedule(ScheduledTick<T> tick) {
        long now = now();
        OwnedContainer<T> owned = this.containers.get(ChunkPos.asLong(tick.pos()));
        if (owned == null) {
            Util.pauseInIde(new IllegalStateException(
                "Trying to schedule tick in not loaded position " + tick.pos()));
            return;
        }

        Region bound = RegionThreadContext.current();
        if (RegionWorkers.isWorkerThread()
            && (bound == null || owned.regionId() != bound.id())) {
            // Wait for the source task first. Replay will defer once more if the destination is
            // still owned when the main thread reaches it.
            DeferredMainThreadWork.defer(
                MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
                deferred(tick, now));
            return;
        }

        LevelRegionIndex currentIndex = this.index;
        if (!RegionWorkers.isWorkerThread() && owned.regionId() >= 0 && currentIndex != null
            && !currentIndex.regionIdle(owned.regionId())) {
            DeferredMainThreadWork.deferForRegion(
                MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
                currentIndex.levelKey(), owned.regionId(), deferred(tick, now));
            return;
        }
        // The hot calls lock inline rather than through locked(), so they never allocate a lambda.
        ReentrantLock lock = owned.ticks().lock;
        lock.lock();
        try {
            owned.ticks().schedule(owned.ticks().inRegionTime(tick, now));
        } finally {
            lock.unlock();
        }
    }

    // The delay begins now, or when the tick gets there if that takes several server ticks. In a
    // slow region, code sees an earlier game time than the other side goes by.
    private Runnable deferred(ScheduledTick<T> tick, long seen) {
        long given = RegionWorkers.withLiveGameTime(this::now);
        long delay = tick.triggerTick() - seen;
        return () -> schedule(at(tick, Math.max(given, now() - 1L) + delay));
    }

    private static <T> ScheduledTick<T> at(ScheduledTick<T> tick, long triggerTick) {
        return triggerTick == tick.triggerTick() ? tick : new ScheduledTick<>(tick.type(),
            tick.pos(), triggerTick, tick.priority(), tick.subTickOrder());
    }

    // Split up here and not where the level calls this, so that what other mods do around that call
    // still happens once, on the main thread. Each region has its own maxAllowedTicks budget, so a
    // region that uses up the cap cannot starve the others.
    @Override
    public void tick(long gameTime, int maxAllowedTicks, BiConsumer<BlockPos, T> ticker) {
        boolean wholeLevel = Config.scopedScheduledTicks && !RegionWorkers.isWorkerThread()
            && !LevelRegionIndex.hasBoundRegion() && !LevelRegionIndex.isUnownedTickPass();
        LevelRegionIndex currentIndex = wholeLevel ? this.levelIndex.get() : null;
        if (currentIndex == null) {
            tickActive(gameTime, maxAllowedTicks, ticker);
        } else {
            currentIndex.tickScheduled(budget -> tickActive(gameTime, budget, ticker),
                maxAllowedTicks);
        }
    }

    // Returns false if the region had to stop before all of them had run.
    private boolean tickActive(long gameTime, int budget, BiConsumer<BlockPos, T> ticker) {
        PhaseStats.measure(PhaseStats.Phase.SCHEDULED_TICKS,
            () -> PhaseStats.measure(this.phase, () -> tickChild(gameTime, budget, ticker)));
        ChildLevelTicks<T> child = activeChild();
        return child == null || child.finished;
    }

    private void tickChild(long gameTime, int maxAllowedTicks, BiConsumer<BlockPos, T> ticker) {
        ChildLevelTicks<T> child = activeChild();
        if (child != null) {
            RegionPause.holding(child.lock, () -> child.tick(gameTime, maxAllowedTicks,(pos, type) -> RegionPause.withoutHeldLocks(() -> {
                ticker.accept(pos, type);
                return true;
            })));
        }
    }

    @Override
    public boolean hasScheduledTick(BlockPos pos, T type) {
        OwnedContainer<T> owned = this.containers.get(ChunkPos.asLong(pos));
        if (owned == null) {
            return false;
        }
        if (!queryIsLocal(owned)) {
            return askMain(owned, () -> hasScheduledTick(pos, type));
        }
        ReentrantLock lock = owned.ticks().lock;
        lock.lock();
        try {
            return owned.ticks().hasScheduledTick(pos, type);
        } finally {
            lock.unlock();
        }
    }

    /** Diagnostics: the region that owns a chunk's container, -1 if unowned, -2 if none loaded. */
    public int ownerIdOf(long chunkPos) {
        OwnedContainer<T> owned = this.containers.get(chunkPos);
        return owned == null ? -2 : owned.regionId();
    }

    /** The time that the delays of a chunk's ticks count from. In a slow region it is behind. */
    public long clockOf(long chunkPos, long now) {
        OwnedContainer<T> owned = this.containers.get(chunkPos);
        return owned == null ? now : locked(owned.ticks(), () -> owned.ticks().clock(now));
    }

    /**
     * Saves the ticks of a chunk. {@code container} saves those that wait there, by the time it is
     * given. This adds those that were due when the region had to stop: they run when it goes on.
     */
    public Tag save(long chunkPos, long now, Function<T, String> name, LongFunction<Tag> container) {
        OwnedContainer<T> owned = this.containers.get(chunkPos);
        if (owned == null) {
            return container.apply(now);
        }
        return locked(owned.ticks(), () -> {
            long clock = owned.ticks().clock(now);
            Tag saved = container.apply(clock);
            if (saved instanceof ListTag list) {
                owned.ticks().dueIn(chunkPos)
                    .forEach(tick -> list.add(SavedTick.saveTick(tick, name, clock)));
            }
            return saved;
        });
    }

    /** Non-reporting preflight before a worker enters a callback that may query ticks. */
    public boolean isOwnedBy(long chunkPos, Region region) {
        OwnedContainer<T> owned = this.containers.get(chunkPos);
        return owned != null && owned.regionId() == region.id();
    }

    @Override
    public boolean willTickThisTick(BlockPos pos, T type) {
        OwnedContainer<T> owned = this.containers.get(ChunkPos.asLong(pos));
        if (owned == null) {
            return false;
        }
        if (!queryIsLocal(owned)) {
            return askMain(owned, () -> willTickThisTick(pos, type));
        }
        ReentrantLock lock = owned.ticks().lock;
        lock.lock();
        try {
            return owned.ticks().willTickThisTick(pos, type);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void clearArea(BoundingBox area) {
        if (RegionWorkers.isWorkerThread()) {
            DeferredMainThreadWork.defer(
                MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
                () -> this.clearArea(area));
            return;
        }
        for (ChildLevelTicks<T> child : schedulers()) {
            locked(child, () -> child.clearArea(area));
        }
    }

    @Override
    public void copyArea(BoundingBox area, Vec3i offset) {
        copyAreaFrom(this, area, offset);
    }

    @Override
    public void copyAreaFrom(LevelTicks<T> source, BoundingBox area, Vec3i offset) {
        if (RegionWorkers.isWorkerThread()) {
            DeferredMainThreadWork.defer(
                MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
                () -> this.copyAreaFrom(source, area, offset));
            return;
        }
        if (!(source instanceof RegionalLevelTicks<?> regionalSource)) {
            super.copyAreaFrom(source, area, offset);
            return;
        }

        @SuppressWarnings("unchecked")
        RegionalLevelTicks<T> typedSource = (RegionalLevelTicks<T>) regionalSource;
        List<ScheduledTick<T>> copied = typedSource.ticksIn(area, now());
        LongSummaryStatistics orders = copied.stream()
            .mapToLong(ScheduledTick::subTickOrder).summaryStatistics();
        long min = orders.getMin();
        long max = orders.getMax();
        for (ScheduledTick<T> tick : copied) {
            schedule(new ScheduledTick<>(tick.type(), tick.pos().offset(offset),
                tick.triggerTick(), tick.priority(), tick.subTickOrder() - min + max + 1L));
        }
    }

    @Override
    public int count() {
        if (RegionWorkers.isWorkerThread()) {
            Integer all = MainThreadCalls.ask(this::count);
            if (all != null) {
                return all;
            }
            ChildLevelTicks<T> child = activeChild();
            RegionTracker.degradeToSerial(
                "scheduled_tick_global_count",
                "a region worker queried the level-wide scheduled-tick count");
            return child == null ? 0 : locked(child, child::count);
        }
        int total = 0;
        for (ChildLevelTicks<T> child : schedulers()) {
            total += locked(child, child::count);
        }
        return total;
    }

    /** Rehomes containers after the index has applied this tick's queued topology changes. */
    public void reconcile(LevelRegionIndex index) {
        this.index = index;
        boolean regional = Config.scopedScheduledTicks;
        long currentTopologyVersion = index.topologyVersion();
        if (!this.containersChanged && this.topologyVersion == currentTopologyVersion
            && this.regionalRouting == regional) {
            return;
        }
        if (this.regionalRouting != regional) {
            // A runtime mode change can touch every owner, rather than a topology-blocked subset.
            index.awaitAllRegions();
        }

        // Before the waits below, in which a chunk can load.
        this.containersChanged = false;
        Set<Integer> active = rehomeContainers(index, regional);
        this.regions.keySet().removeIf(id -> !active.contains(id));
        this.regionalRouting = regional;
        this.topologyVersion = currentTopologyVersion;
    }

    private Set<Integer> rehomeContainers(LevelRegionIndex index, boolean regional) {
        long now = index.level().getGameTime();
        Set<Integer> active = new HashSet<>();
        Map<Move<T>, LongSet> moves = new LinkedHashMap<>();
        for (Map.Entry<Long, OwnedContainer<T>> entry : this.containers.entrySet()) {
            long key = entry.getKey();
            OwnedContainer<T> owned = entry.getValue();
            Region region = regional ? index.regionForChunk(new ChunkPos(key)) : null;
            int targetId = region == null ? UNOWNED : region.id();
            if (targetId >= 0) {
                active.add(targetId);
            }
            if (targetId == owned.regionId()) {
                continue;
            }

            // A chunk that was loaded meanwhile may join a region that still runs its own ticks.
            index.awaitRegion(owned.regionId());
            index.awaitRegion(targetId);
            ChunkPos pos = new ChunkPos(key);
            Move<T> move = new Move<>(owned.ticks(),
                targetId < 0 ? this.unowned : child(targetId));
            moveLocked(move, () ->
                move.target().takeOver(pos, owned.container(), move.source(), now));
            moves.computeIfAbsent(move, ignored -> new LongOpenHashSet()).add(key);
            this.containers.replace(key, owned,
                new OwnedContainer<>(owned.container(), move.target(), targetId));
        }
        // Together, so that they stay in order and the queue is searched only once.
        moves.forEach((move, chunks) -> moveLocked(move, () ->
            move.target().takeOverDue(chunks, move.source(), now)));
        return active;
    }

    // Both regions are idle, so no other thread waits for one of the two locks while it holds the
    // other.
    private static void moveLocked(Move<?> move, Runnable action) {
        locked(move.source(), () -> locked(move.target(), action));
    }

    private boolean queryIsLocal(OwnedContainer<T> owned) {
        if (!RegionWorkers.isWorkerThread()) {
            LevelRegionIndex currentIndex = this.index;
            if (currentIndex != null && currentIndex.level().getServer().isSameThread()) {
                // Or this would wait for all ticks that are due there.
                currentIndex.awaitRegion(owned.regionId());
            }
            return true;
        }
        Region bound = RegionThreadContext.current();
        return bound != null && owned.regionId() == bound.id();
    }

    // On a worker, for a chunk of no region or of another one, which the main thread waits for.
    private boolean askMain(OwnedContainer<T> owned, Supplier<Boolean> query) {
        Boolean answer = MainThreadCalls.ask(query);
        if (answer != null) {
            return answer;
        }
        RegionTracker.degradeToSerial("scheduled_tick_cross_region",
            "a region worker queried scheduled ticks owned by "
                + (owned.regionId() < 0 ? "the unowned scheduler" : "region#" + owned.regionId()));
        return false;
    }

    private ChildLevelTicks<T> activeChild() {
        Region region = RegionThreadContext.current();
        return this.regionalRouting && region != null
            ? this.regions.get(region.id())
            : this.unowned;
    }

    private ChildLevelTicks<T> child(int regionId) {
        return this.regions.computeIfAbsent(regionId,
            ignored -> new ChildLevelTicks<>(this.tickCheck, this.profiler, true));
    }

    private List<ChildLevelTicks<T>> schedulers() {
        List<ChildLevelTicks<T>> result = new ArrayList<>(this.regions.size() + 1);
        result.add(this.unowned);
        result.addAll(this.regions.values());
        return result;
    }

    // As the current thread sees it.
    private long now() {
        LevelRegionIndex currentIndex = this.index;
        return currentIndex == null ? NEVER : currentIndex.level().getGameTime();
    }

    private List<ScheduledTick<T>> ticksIn(BoundingBox area, long now) {
        Predicate<ScheduledTick<T>> inside = tick -> area.isInside(tick.pos());
        List<ScheduledTick<T>> result = new ArrayList<>();
        for (ChildLevelTicks<T> child : schedulers()) {
            Consumer<ScheduledTick<T>> add = tick -> result.add(child.inGameTime(tick, now));
            locked(child, () -> {
                LevelTicksAccessor<T> accessor = child.accessor();
                accessor.tessellate$alreadyRunThisTick().stream().filter(inside).forEach(add);
                accessor.tessellate$toRunThisTick().stream().filter(inside).forEach(add);
                Long2ObjectMap<LevelChunkTicks<T>> containers = accessor.tessellate$allContainers();
                int minX = SectionPos.blockToSectionCoord(area.minX());
                int minZ = SectionPos.blockToSectionCoord(area.minZ());
                int maxX = SectionPos.blockToSectionCoord(area.maxX());
                int maxZ = SectionPos.blockToSectionCoord(area.maxZ());
                for (int x = minX; x <= maxX; x++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        LevelChunkTicks<T> container = containers.get(ChunkPos.asLong(x, z));
                        if (container != null) {
                            container.getAll().filter(inside).forEach(add);
                        }
                    }
                }
            });
        }
        return result;
    }

    private static void locked(ChildLevelTicks<?> child, Runnable action) {
        child.lock.lock();
        try {
            action.run();
        } finally {
            child.lock.unlock();
        }
    }

    private static <R> R locked(ChildLevelTicks<?> child, Supplier<R> action) {
        child.lock.lock();
        try {
            return action.get();
        } finally {
            child.lock.unlock();
        }
    }
}
