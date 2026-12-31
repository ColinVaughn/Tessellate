package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.slf4j.Logger;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.guard.Ownership;
import org.texboobcat.tessellate.guard.RegionThreadContext;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;

// Status changes arrive incrementally from ChunkMapMixin. The periodic full verify is only a
// self-heal for missed transitions; it reads vanilla's entity-visibility map rather than ticket
// levels, which run ahead of asynchronous chunk promotion and demotion.
public final class LevelRegionIndex implements RegionizerListener {

    // Methods added to Level by LevelMixin.
    public interface RegionalLevelAccess {
        void tessellate$leasePos(BlockPos pos);
        Int2ObjectMap<List<TickingBlockEntity>> tessellate$prepareRegionalBlockEntities(
            LevelRegionIndex index);
        // Adds the block entities registered since tessellate$prepareRegionalBlockEntities.
        void tessellate$addNewBlockEntities(LevelRegionIndex index,
                                            Int2ObjectMap<List<TickingBlockEntity>> tickers);
        // Returns true once every ticker had its turn; see WorkCursor.advance.
        boolean tessellate$tickRegionalBlockEntities(WorkCursor<TickingBlockEntity> tickers);
        void tessellate$finishRegionalBlockEntities();
    }

    // Methods added to ServerChunkCache by ServerChunkCacheMixin.
    public interface RegionalChunkAccess {
        void tessellate$prepareRegionalChunks(LevelRegionIndex index);
        /** Vanilla's mob count, split into this many parts. For tests. */
        net.minecraft.world.level.NaturalSpawner.SpawnState tessellate$countMobs(int parts);
        RegionalChunkWork tessellate$regionalChunkWork();
        /** False once a chunk started to tick without being reported. */
        boolean tessellate$chunksAnnounceTicking();
        @Nullable ChunkAccess tessellate$getChunkForWorker(int x, int z, ChunkStatus status,
                                                           boolean load);
        /** Marks the chunk, also if it is in memory only until it is unloaded. */
        void tessellate$markUnsaved(int x, int z);
        /** An always-empty chunk of this level, for worker reads of positions with no chunk. */
        net.minecraft.world.level.chunk.EmptyLevelChunk tessellate$emptyChunk();
    }

    // tickRegion makes the step that ticks a region's chunks. It returns true once it is done, and
    // otherwise goes on where it stopped when run again.
    public record RegionalChunkWork(
        Function<RegionRun, BooleanSupplier> tickRegion,
        Runnable tickUnowned,
        Consumer<Region> finishRegion,
        Runnable finishGlobal) {
    }

    // Values a surviving task must not reread from next tick's mutable region state.
    public record RegionRun(Region region, double share, int slice, int sliceWidth) {
        public boolean includes(int key) {
            return Region.isInSlice(key, this.slice, this.sliceWidth);
        }
    }

    private static final Logger LOGGER = LogUtils.getLogger();
    private final ServerLevel level;
    private final String levelKey;
    private final Regionizer regionizer;

    private final LongSet tickingChunks = new LongOpenHashSet();
    private final LongSet scratch = new LongOpenHashSet();

    private final Int2ObjectMap<RegionTickState> states = new Int2ObjectOpenHashMap<>();

    // Ticking entities whose chunk maps to no region. Should stay empty; it exists so a gap in
    // region tracking can never silently stop an entity from ticking.
    private final RegionTickState orphans = new RegionTickState(-1);

    private final DeferredEntityCallbacks deferredCallbacks = new DeferredEntityCallbacks();

    // Positional compatibility work resolves owners at execution time.
    private final RegionalTaskQueue regionWork = new RegionalTaskQueue();

    // Resolved lazily: the level is not fully built when this index is created.
    private net.minecraft.world.level.entity.LevelCallback<Entity> levelCallbacks;

    private int ticksSinceVerify;
    private long lastUpdateNanos;
    private long lastVerifyNanos;
    private long peakVerifyNanos;
    private boolean verified;
    private long discrepancies;
    private long entityDiscrepancies;
    private long lastEntityTickNanos;
    private int lastParallelRegions;
    private int lastSkippedRegions;
    private int lastThrottledRegions;
    private int lastUnfinishedRegions;
    // Only the main thread writes it.
    private volatile int linkTick;
    private long serverTick;
    private long topologyVersion;
    private final List<RegionTickWork.ScheduledDrain> scheduledDrains = new ArrayList<>(2);
    private final RegionalBlockEvents blockEvents;
    private final RegionalBlockEntities blockEntities;
    private final UnownedTickers unownedTickers;
    private final RegionTurns turns;
    private BooleanSupplier blockEventDrain;
    private boolean fullRegionTickExecuted;
    private static final ThreadLocal<Boolean> UNOWNED_TICK_PASS = new ThreadLocal<>();
    // Regions touched by queued topology changes are not dispatched before the change applies.
    private final it.unimi.dsi.fastutil.ints.IntOpenHashSet topologyBlocked =
        new it.unimi.dsi.fastutil.ints.IntOpenHashSet();

    public LevelRegionIndex(ServerLevel level) {
        this.level = level;
        this.levelKey = level.dimension().location().toString();
        int mergeRadius = SectionLeases.mergeRadius(Config.mergeRadius, Config.sectionShift);
        if (mergeRadius != Config.mergeRadius) {
            LOGGER.info("[{}] using mergeRadius {} instead of {}: with sectionShift {} regions "
                    + "would be closer together than a conduit reaches",
                this.levelKey, mergeRadius, Config.mergeRadius, Config.sectionShift);
        }
        this.regionizer = new Regionizer(Config.sectionShift, mergeRadius, this);
        this.blockEntities = new RegionalBlockEntities(this.levelKey, this.regionizer, this.states,
            this.orphans);
        this.unownedTickers = new UnownedTickers(this);
        this.turns = new RegionTurns(this,
            region -> this.states.computeIfAbsent(region.id(), RegionTickState::new));
        this.blockEvents = new RegionalBlockEvents(level, this);
    }

    public ServerLevel level() {
        return this.level;
    }

    public String levelKey() {
        return this.levelKey;
    }

    public Regionizer regionizer() {
        return this.regionizer;
    }

    public long topologyVersion() {
        return this.topologyVersion;
    }

    public RegionalBlockEvents blockEvents() {
        return this.blockEvents;
    }

    public RegionalBlockEntities blockEntities() {
        return this.blockEntities;
    }

    public int tickingChunkCount() {
        return this.tickingChunks.size();
    }

    public long lastUpdateNanos() {
        return this.lastUpdateNanos;
    }

    public long lastVerifyNanos() {
        return this.lastVerifyNanos;
    }

    public long peakVerifyNanos() {
        return this.peakVerifyNanos;
    }

    public long discrepancies() {
        return this.discrepancies;
    }

    public long entityDiscrepancies() {
        return this.entityDiscrepancies;
    }

    public long lastEntityTickNanos() {
        return this.lastEntityTickNanos;
    }

    public int orphanEntityCount() {
        return this.orphans.entityCount();
    }

    @Nullable
    public RegionTickState stateFor(Region region) {
        return this.states.get(region.id());
    }

    public void onEntityStartTicking(Entity entity) {
        stateForEntity(entity).addEntity(entity);
    }

    public void onEntityStopTicking(Entity entity) {
        CarriedEntities.forget(entity);
        RegionTickState owner = findOwner(entity);
        if (owner != null) {
            owner.removeEntity(entity);
        }
    }

    public void onEntitySectionChange(Entity entity) {
        RegionTickState owner = findOwner(entity);
        if (owner == null) {
            return;
        }
        RegionTickState target = stateForEntity(entity);
        if (owner != target) {
            owner.removeEntity(entity);
            target.addEntity(entity);
        }
    }

    private RegionTickState stateForEntity(Entity entity) {
        Region region = this.regionizer.regionForChunkLong(entity.chunkPosition().toLong());
        if (region == null) {
            return this.orphans;
        }
        return this.states.computeIfAbsent(region.id(), RegionTickState::new);
    }

    // Searches by identity: the entity's position may already point at a different region.
    @Nullable
    private RegionTickState findOwner(Entity entity) {
        if (this.orphans.containsEntity(entity)) {
            return this.orphans;
        }
        Region region = this.regionizer.regionForChunkLong(entity.chunkPosition().toLong());
        if (region != null) {
            RegionTickState state = this.states.get(region.id());
            if (state != null && state.containsEntity(entity)) {
                return state;
            }
        }
        for (RegionTickState state : this.states.values()) {
            if (state.containsEntity(entity)) {
                return state;
            }
        }
        return null;
    }

    // Replaces entityTickList.forEach. Every region is snapshotted before any is ticked, so an
    // entity crossing a region boundary mid-phase still ticks exactly once, matching vanilla's
    // EntityTickList active/passive swap.
    public void tickEntitiesByRegion(Consumer<Entity> consumer) {
        if (usesFullRegionTick()) {
            tickFullRegions(consumer, true);
            return;
        }
        long start = System.nanoTime();
        RegionWorkers.awaitAsyncTasks();

        boolean canParallelise = Config.parallelTickingConfigured()
            && RegionTracker.parallelAllowed()
            && RegionWorkers.isRunning();
        this.regionWork.dispatch(this.regionizer.regions(), this.levelKey,
            pos -> this.regionizer.regionForChunk(pos.getX() >> 4, pos.getZ() >> 4),
            canParallelise);
        List<RegionTickState> ordered = new ArrayList<>(this.states.size());
        int throttled = snapshotEntityStates(ordered);
        this.lastSkippedRegions = 0;
        this.lastThrottledRegions = throttled;

        List<Entity> orphanSnapshot = this.orphans.entityCount() > 0
            ? this.orphans.snapshot()
            : List.of();

        tickEntityStates(ordered, consumer, canParallelise);

        tickOrphanEntities(orphanSnapshot, consumer);
        this.orphans.clearSnapshot();

        // With a barrier the workers are idle here, so replaying now keeps lifecycle updates in
        // the tick that raised them.
        if (!RegionWorkers.anyTaskInFlight()) {
            this.drainDeferredCallbacks();
        }

        this.lastEntityTickNanos = System.nanoTime() - start;
    }

    public boolean usesFullRegionTick() {
        return Config.parallelTickingConfigured()
            && Config.scopedEntityTicking
            && Config.scopedBlockEntityTicking
            && Config.scopedScheduledTicks
            && this.blockEvents.regionalRouting()
            && RegionTracker.parallelAllowed()
            && RegionWorkers.isRunning();
    }

    /**
     * Runs {@code body} for each region and for the chunks without one, now or on the workers later
     * in this tick. It takes a budget, and returns false if the region had to stop early.
     */
    public void tickScheduled(IntPredicate body, int fullBudget) {
        if (usesFullRegionTick()) {
            this.scheduledDrains.add(new RegionTickWork.ScheduledDrain(body, fullBudget));
        } else {
            runPerRegionThenUnbound(body::test, fullBudget);
        }
    }

    // The body returns whether it got to the end of its queue.
    public void captureBlockEventDrain(BooleanSupplier body) {
        this.blockEventDrain = body;
    }

    public boolean fullRegionTickExecuted() {
        return this.fullRegionTickExecuted;
    }

    // Runs scheduled/chunk work even when vanilla suppresses the idle entity phase.
    public void finishFullRegionTickIfNeeded() {
        if (usesFullRegionTick() && !this.fullRegionTickExecuted) {
            tickFullRegions(entity -> { }, false);
        }
    }

    private void tickFullRegions(Consumer<Entity> entityConsumer, boolean tickEntityPhase) {
        this.fullRegionTickExecuted = true;
        long start = System.nanoTime();
        RegionalLevelAccess levelAccess = (RegionalLevelAccess) this.level;
        RegionalChunkAccess chunkAccess = (RegionalChunkAccess) this.level.getChunkSource();
        RegionalChunkWork chunkWork = chunkAccess.tessellate$regionalChunkWork();
        Int2ObjectMap<List<TickingBlockEntity>> blockEntities = tickEntityPhase
            ? levelAccess.tessellate$prepareRegionalBlockEntities(this)
            : Int2ObjectMaps.emptyMap();
        RegionTickWork work = new RegionTickWork(this.level.getGameTime(),
            List.copyOf(this.scheduledDrains), chunkWork, this.blockEventDrain, blockEntities,
            entityConsumer, tickEntityPhase, levelAccess);

        List<Region> regions = new ArrayList<>(this.regionizer.regions());
        if (Config.asyncRegionLoops) {
            tickFullRegionsAsync(regions, work);
            finishFullRegionTick(start);
            return;
        }
        RegionWorkers.awaitAsyncTasks();

        List<Runnable> tasks = this.turns.barrierTasks(regions, work);
        this.lastThrottledRegions = (int) regions.stream()
            .filter(region -> region.tickDivisor() > 1).count();
        this.lastParallelRegions = tasks.size();
        this.lastSkippedRegions = 0;
        this.lastUnfinishedRegions = 0;

        List<Entity> orphanSnapshot = tickEntityPhase && this.orphans.entityCount() > 0
            ? this.orphans.snapshot()
            : List.of();

        RegionWorkers.runAllAndWait(tasks);

        tickUnownedRegionWork(work);
        // Custom spawners are main-thread work. The chunk batch leases their player regions
        // before running them, so prior slow regions do not require a global barrier.
        chunkWork.finishGlobal().run();
        if (tickEntityPhase) {
            tickOrphanEntities(orphanSnapshot, entityConsumer);
            this.orphans.clearSnapshot();
            tickUnownedBlockEntities(work, work.tickersOf(-1));
        }

        this.drainDeferredCallbacks();
        DeferredMainThreadWork.drain();
        if (tickEntityPhase) {
            levelAccess.tessellate$finishRegionalBlockEntities();
        }
        for (Region region : regions) {
            chunkWork.finishRegion().accept(region);
        }
        finishFullRegionTick(start);
    }

    private void tickUnownedRegionWork(RegionTickWork work) {
        drainRegionWork(null);
        RegionWorkers.tickingBlocks(true);
        try {
            runUnownedScheduledDrains(work.drains());
            work.chunks().tickUnowned().run();
            if (work.blockEvents() != null) {
                work.blockEvents().getAsBoolean();
            }
        } finally {
            RegionWorkers.tickingBlocks(false);
        }
    }

    // On the main thread, which always gets to the end.
    private static void tickUnownedBlockEntities(RegionTickWork work,
                                                 List<TickingBlockEntity> tickers) {
        work.level().tessellate$tickRegionalBlockEntities(new WorkCursor<>(tickers));
    }

    private void finishFullRegionTick(long start) {
        this.scheduledDrains.clear();
        this.blockEventDrain = null;
        this.lastEntityTickNanos = System.nanoTime() - start;
    }

    private int snapshotEntityStates(List<RegionTickState> ordered) {
        int throttled = 0;
        for (Region region : this.regionizer.regions()) {
            RegionTickState state = this.states.get(region.id());
            if (state == null || state.entityCount() == 0) {
                continue;
            }
            if (region.tickDivisor() > 1) {
                throttled++;
            }
            state.snapshot();
            ordered.add(state);
        }
        return throttled;
    }

    private void tickEntityStates(List<RegionTickState> ordered, Consumer<Entity> consumer,
                                  boolean canParallelise) {
        if (canParallelise && ordered.size() > 1) {
            List<Runnable> tasks = new ArrayList<>(ordered.size());
            for (RegionTickState state : ordered) {
                Region region = this.regionizer.regionForId(state.regionId());
                tasks.add(() -> tickOneRegion(region, state, consumer));
            }
            this.lastParallelRegions = tasks.size();
            RegionWorkers.runAllAndWait(tasks);
            return;
        }

        this.lastParallelRegions = 0;
        for (RegionTickState state : ordered) {
            tickOneRegion(this.regionizer.regionForId(state.regionId()), state, consumer);
        }
    }

    private static void tickOrphanEntities(List<Entity> orphans, Consumer<Entity> consumer) {
        if (orphans.isEmpty()) {
            return;
        }
        PhaseStats.measure(PhaseStats.Phase.ENTITIES, () -> {
            for (Entity entity : orphans) {
                consumer.accept(entity);
            }
        });
    }

    private static void tickEntity(Entity entity, Consumer<Entity> consumer) {
        CompatibilityTicks.tickEntity(entity, consumer);
    }

    public void enqueueRegionWork(BlockPos pos, Runnable work) {
        this.regionWork.add(pos, work);
    }

    void drainRegionWork(@Nullable Region region) {
        this.regionWork.drain(region, pos -> this.regionizer.regionForChunk(
            pos.getX() >> 4, pos.getZ() >> 4));
    }

    private void tickFullRegionsAsync(List<Region> regions, RegionTickWork work) {
        tickUnownedRegionWork(work);
        work.chunks().finishGlobal().run();
        this.drainDeferredCallbacks();
        DeferredMainThreadWork.drain();

        List<Entity> orphanSnapshot = work.entityPhase() && this.orphans.entityCount() > 0
            ? new ArrayList<>(this.orphans.snapshot())
            : List.of();
        tickOrphanEntities(orphanSnapshot, work.entityTick());
        this.orphans.clearSnapshot();
        List<TickingBlockEntity> unowned = this.unownedTickers.ready(this.serverTick,
            work.tickersOf(-1));
        if (work.entityPhase()) {
            tickUnownedBlockEntities(work, unowned);
        }

        RegionTurns.Counts counts = this.turns.start(regions, work, this::mayStart);
        this.lastParallelRegions = counts.started();
        this.lastSkippedRegions = counts.skipped();
        this.lastThrottledRegions = counts.throttled();
        this.lastUnfinishedRegions = counts.unfinished();
    }

    private boolean mayStart(Region region) {
        return !this.topologyBlocked.contains(region.id()) && !this.unownedTickers.holds(region);
    }

    public int startLateTurns() {
        return this.turns.hasLate() && Config.asyncRegionLoops && usesFullRegionTick()
            && this.level.tickRateManager().runsNormally()
            ? this.turns.startLate(this::mayStart)
            : 0;
    }

    // Replays what the idle regions left, so that the entities and block entities they made get into
    // the passes they start now.
    void takeOverWhatRegionsMade(RegionTickWork work) {
        this.drainDeferredCallbacks();
        DeferredMainThreadWork.drain();
        if (work.entityPhase()) {
            work.level().tessellate$addNewBlockEntities(this, work.tickers());
        }
    }

    public static RegionRun runFor(Region region) {
        return new RegionRun(region, region.tickShare(), region.currentSlice(),
            region.sliceWidth());
    }

    private void runUnownedScheduledDrains(List<RegionTickWork.ScheduledDrain> drains) {
        UNOWNED_TICK_PASS.set(Boolean.TRUE);
        try {
            for (RegionTickWork.ScheduledDrain drain : drains) {
                drain.body().test(drain.fullBudget());
            }
        } finally {
            UNOWNED_TICK_PASS.remove();
        }
    }

    public static boolean isUnownedTickPass() {
        return Boolean.TRUE.equals(UNOWNED_TICK_PASS.get());
    }

    public boolean ownsChunk(long chunkPos) {
        return this.regionizer.regionForChunkLong(chunkPos) != null;
    }

    // The thread binding must be cleared in finally: workers are reused, and a stale binding would
    // attribute the next region's accesses to this one.
    private void tickOneRegion(@Nullable Region region, RegionTickState state, Consumer<Entity> consumer) {
        long regionStart = System.nanoTime();
        int slice = region == null ? -1 : region.currentSlice();
        if (region != null) {
            region.recordExecutionThread(Thread.currentThread().getName(),
                RegionWorkers.currentWorkerIndex());
            RegionThreadContext.enter(region, this.levelKey);
        }
        try {
            drainRegionWork(region);
            PhaseStats.measure(PhaseStats.Phase.ENTITIES, () -> {
                for (Entity entity : state.currentSnapshot()) {
                    if (slice >= 0 && !region.memberInSlice(entity.getId(), slice)
                        && !RegionTurn.isPlayer(entity)) {
                        continue;
                    }
                    tickEntity(entity, consumer);
                }
            });
        } finally {
            if (region != null) {
                RegionThreadContext.exit();
                region.recordTick(System.nanoTime() - regionStart);
            }
            state.clearSnapshot();
        }
    }

    // Scheduled-tick drains filter by the bound region, so the final unbound pass catches
    // positions no region owns. Sequential: these subsystems still share level-global state.
    // Main thread only. A serial fallback can begin mid-tick while an async region is still
    // running; ticking its chunks here would race it, and RegionalLevelTicks holds the region's
    // scheduler monitor while a write in a tick waits on the region's lease, which can deadlock.
    public void runPerRegionThenUnbound(java.util.function.IntConsumer body, int fullBudget) {
        RegionWorkers.awaitAsyncTasks();
        for (Region region : this.regionizer.regions()) {
            // A smaller budget rather than a skipped tick: LevelTicks keeps what does not fit
            // queued, so a throttled region drains at a steady reduced rate instead of in bursts.
            int budget = Math.max(1, (int) (fullBudget * region.tickShare()));
            RegionThreadContext.enter(region, this.levelKey);
            try {
                drainRegionWork(region);
                body.accept(budget);
            } finally {
                RegionThreadContext.exit();
            }
        }
        UNOWNED_TICK_PASS.set(Boolean.TRUE);
        try {
            drainRegionWork(null);
            body.accept(fullBudget);
        } finally {
            UNOWNED_TICK_PASS.remove();
        }
    }

    // A natural-spawn hook can trip the global guard before the full region envelope runs.
    // Preserve the scheduled work already captured earlier in this tick before serial fallback.
    public void drainCapturedScheduledFallback() {
        for (RegionTickWork.ScheduledDrain drain : List.copyOf(this.scheduledDrains)) {
            runPerRegionThenUnbound(drain.body()::test, drain.fullBudget());
        }
        this.scheduledDrains.clear();
    }

    public void runPerRegionThenUnbound(Runnable body) {
        RegionWorkers.awaitAsyncTasks();
        for (Region region : this.regionizer.regions()) {
            RegionThreadContext.enter(region, this.levelKey);
            try {
                drainRegionWork(region);
                body.run();
            } finally {
                RegionThreadContext.exit();
            }
        }
        drainRegionWork(null);
        body.run();
    }

    public static boolean boundRegionOwns(long chunkPos) {
        RegionThreadContext.Binding binding = RegionThreadContext.currentBinding();
        return binding != null && binding.region().ownsChunkLong(chunkPos);
    }

    /**
     * Main thread: waits for the regions whose workers may write to the chunk. False if one of them
     * is still in the middle of its tick, because it waits for the main thread.
     */
    public boolean finishTicksAround(long chunkPos) {
        if (!RegionWorkers.anyTaskInFlight()) {
            return true;
        }
        long cell = RegionSectionPos.fromChunkLong(chunkPos, this.regionizer.sectionShift());
        boolean finished = true;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                Region region = this.regionizer.regionForSection(RegionSectionPos.pack(
                    RegionSectionPos.x(cell) + dx, RegionSectionPos.z(cell) + dz));
                if (region != null && !regionIdle(region.id())) {
                    awaitRegion(region.id());
                    finished &= regionIdle(region.id());
                }
            }
        }
        return finished;
    }

    public static boolean hasBoundRegion() {
        return RegionThreadContext.currentBinding() != null;
    }

    public int lastThrottledRegions() {
        return this.lastThrottledRegions;
    }

    public int lastParallelRegions() {
        return this.lastParallelRegions;
    }

    public int lastSkippedRegions() {
        return this.lastSkippedRegions;
    }

    public int lastUnfinishedRegions() {
        return this.lastUnfinishedRegions;
    }

    // Only queues; tick() applies the queue so region identity is stable for a whole tick.
    public void onChunkStatusChange(long chunkPos, boolean entityTicking) {
        if (entityTicking) {
            // Only a change to the set of ticking sections is topology work. Chunks joining a
            // section that already ticks happen on every player chunk crossing, and blocking the
            // neighborhood for them made those regions skip ticks for nothing.
            if (this.tickingChunks.add(chunkPos) && this.regionizer.queueAddChunkLong(chunkPos)) {
                // One cell more than what merges. A worker there may be searching a cell that the
                // section's region writes to from now on.
                blockTopologyAround(chunkPos, this.regionizer.mergeRadius() + 1);
            }
        } else if (this.tickingChunks.contains(chunkPos)) {
            // Finish the current owner before unload can inspect or snapshot the chunk, then block
            // the region so the next tick cannot reclaim it before queued removal is applied.
            this.leaseChunk(chunkPos);
            if (this.tickingChunks.remove(chunkPos)
                && this.regionizer.queueRemoveChunkLong(chunkPos)) {
                blockTopologyAround(chunkPos, this.regionizer.mergeRadius());
            }
        }
    }

    // Start of the level tick, before any ticking subsystem runs.
    public void tick() {
        resetTickState();

        boolean initialVerify = !this.verified;
        boolean verifyNow = shouldVerify(initialVerify);
        prepareVerification(verifyNow, initialVerify);
        applyPendingTopology();

        if (!Config.asyncRegionLoops || !usesFullRegionTick()) {
            // These modes tick everything in a region themselves.
            awaitAllRegions();
            this.states.values().forEach(RegionTickState::dropTurn);
        }

        this.blockEvents.reconcile();

        // Membership must be checked against the topology the scan just produced. Checking it
        // inside verify() briefly classified valid entities as orphans until update() ran.
        if (verifyNow) {
            verifyEntities();
        }

        updateRegionCosts();
        RegionThrottle.apply(this.regionizer.regions(),
            Config.asyncRegionLoops && usesFullRegionTick());
    }

    // As tick() does for chunks, between the start of the level tick and the first subsystem that
    // ticks. The linked regions are idle.
    boolean updateLinks() {
        this.regionizer.queueLinks(RegionLinks.collect(this.level,
            this.regionizer.sectionShift(), this.regionizer.links()));
        this.linkTick++;
        if (!this.regionizer.hasPendingChanges()) {
            return false;
        }
        applyPendingTopology();
        this.blockEvents.reconcile();
        return true;
    }

    // How often the links have been updated. See CarriedEntities.
    int linkTick() {
        return this.linkTick;
    }

    private void resetTickState() {
        // Only the region entity path sets this, so a stale value would misreport the vanilla path.
        this.lastEntityTickNanos = 0L;
        this.lastUpdateNanos = 0L;
        this.scheduledDrains.clear();
        this.blockEventDrain = null;
        this.fullRegionTickExecuted = false;
        this.turns.dropLate();
        this.serverTick++;
    }

    private boolean shouldVerify(boolean initialVerify) {
        return initialVerify || Config.verifyIntervalTicks > 0
            && ++this.ticksSinceVerify >= Config.verifyIntervalTicks;
    }

    private void prepareVerification(boolean verifyNow, boolean initialVerify) {
        // A repair pass can find arbitrary drift, so unlike incremental changes it needs every
        // region idle.
        if (verifyNow && RegionWorkers.anyTaskInFlight()) {
            RegionWorkers.awaitIdle();
        }

        if (!RegionTracker.parallelAllowed()) {
            awaitAllRegions();
        }

        if (verifyNow) {
            this.ticksSinceVerify = 0;
            verify(initialVerify);
        }
    }

    private void applyPendingTopology() {
        if (this.regionizer.hasPendingChanges()) {
            MainThreadBoundaries.measure(MainThreadBoundaries.Boundary.TOPOLOGY_BARRIER,
                MainThreadBoundaries.globalSource(this.levelKey), () -> {
                    int blocked;
                    do {
                        blocked = this.topologyBlocked.size();
                        awaitBlockedTopology();
                        // The wait can make callbacks and handoffs ready. Replay them against the
                        // old ownership map before changing that map. They can load chunks, and
                        // the change then affects more regions.
                        drainDeferredCallbacks();
                        DeferredMainThreadWork.drain();
                    } while (this.topologyBlocked.size() > blocked);
                    long start = System.nanoTime();
                    this.regionizer.update();
                    this.topologyVersion++;
                    rehomeOrphans();
                    this.topologyBlocked.clear();
                    this.lastUpdateNanos += System.nanoTime() - start;
                });
        } else {
            // An add/remove pair can cancel in Regionizer's queue during one server tick. The
            // affected regions were already leased, and with no net topology work they may run.
            this.topologyBlocked.clear();
        }
    }

    private void updateRegionCosts() {
        boolean mayFallBehind = Config.asyncRegionLoops && usesFullRegionTick();
        for (Region region : this.regionizer.regions()) {
            if (mayFallBehind) {
                region.updatePace();
            } else {
                region.resetPace();
            }
            // Must happen before any subsystem reads currentSlice() this tick.
            if (!mayFallBehind || hasBegunSlice(region)) {
                region.advanceSlice();
            }
            // lastTickNanos covers only the slice that ran; scale it back to the whole region or
            // the throttle would immediately undo itself.
            region.updateCost(
                (long) (region.lastTickNanos() / region.lastTickShare()),
                (long) (region.lastBlockEntityNanos() / region.lastTickShare()));
        }
    }

    private boolean hasBegunSlice(Region region) {
        return this.states.get(region.id()).hasBegunSlice(region.sliceNumber());
    }

    // Waits for the one region owning this cell rather than a global barrier, so a slow region
    // only stalls main-thread operations that target it.
    public void leaseCell(long cell) {
        Region region = this.regionizer.regionForSection(cell);
        if (region == null) {
            return;
        }
        awaitRegion(region.id());
    }

    void awaitRegion(int regionId) {
        RegionTickState state = this.states.get(regionId);
        if (state != null) {
            state.awaitIdle();
        }
    }

    // Whether the unowned block entities around this position skipped the current server tick,
    // because a region near them is still running.
    public boolean unownedTickersWait(BlockPos pos) {
        return this.unownedTickers.isWaiting(this.serverTick, pos);
    }

    public void leaseChunk(long chunkPos) {
        this.leaseCell(RegionSectionPos.fromChunkLong(chunkPos, this.regionizer.sectionShift()));
    }

    // For a player's connection tick. The player has had its tick in the region afterwards, even if
    // the region got no worker or had to sit this one out.
    public void leasePlayer(ServerPlayer player) {
        long chunkPos = player.chunkPosition().toLong();
        this.leaseChunk(chunkPos);
        Region region = this.regionizer.regionForChunkLong(chunkPos);
        RegionTickState state = region == null ? null : this.states.get(region.id());
        if (state != null && state.turn() != null) {
            state.turn().tickPlayersWithoutWorker(state::holds);
        }
    }

    public boolean regionIdle(int regionId) {
        RegionTickState state = this.states.get(regionId);
        return state == null || !state.isInFlight();
    }

    // False if the region is behind: its latest turn ended before it got to the new pass. Work that
    // belongs to a region's tick waits for that, so it slows down with the region. While the region
    // runs there is no telling.
    public boolean startedLastPass(int regionId) {
        RegionTickState state = this.states.get(regionId);
        return state == null || state.isInFlight() || state.startedNewPass();
    }

    public boolean chunkIdle(long chunkPos) {
        Region region = this.regionizer.regionForChunkLong(chunkPos);
        return region == null || regionIdle(region.id());
    }

    public void awaitAllRegions() {
        for (RegionTickState state : this.states.values()) {
            state.gate().awaitIdleWithOthers();
        }
    }

    private void blockTopologyAround(long chunkPos, int radius) {
        // No waiting here: the caller may hold a vanilla lock a running region also needs. The
        // next tick waits in awaitBlockedTopology before applying the change.
        long cell = RegionSectionPos.fromChunkLong(chunkPos, this.regionizer.sectionShift());
        int x = RegionSectionPos.x(cell);
        int z = RegionSectionPos.z(cell);
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                Region region = this.regionizer.regionForSection(
                    RegionSectionPos.pack(x + dx, z + dz));
                if (region != null) {
                    this.topologyBlocked.add(region.id());
                }
            }
        }
    }

    private void awaitBlockedTopology() {
        // Copies, as a wait can load a chunk for a worker, and so block more regions.
        for (int regionId : List.copyOf(this.topologyBlocked)) {
            awaitRegion(regionId);
        }
        for (Region region : List.copyOf(this.regionizer.regionsToRelink())) {
            awaitRegion(region.id());
        }
    }

    void leaseLinkedRegions() {
        for (Region region : this.regionizer.linkedRegions()) {
            awaitRegion(region.id());
        }
    }

    // Reports rather than prevents: each hit marks a call site that still needs a lease.
    public void assertCellNotInFlight(long cell) {
        if (!RegionThreadContext.onMainThread()) {
            return;
        }
        Region region = this.regionizer.regionForSection(cell);
        if (region == null) {
            return;
        }
        RegionTickState state = this.states.get(region.id());
        if (state != null && state.gate().isBusy()) {
            Ownership.reportMainThreadRace(this.levelKey, region.id(), cell,
                RegionTracker.violations(), Config.strictGuard);
        }
    }

    public DeferredEntityCallbacks deferredCallbacks() {
        return this.deferredCallbacks;
    }

    // Main thread only.
    public void drainDeferredCallbacks() {
        if (this.deferredCallbacks.isEmpty()) {
            return;
        }
        if (this.levelCallbacks == null) {
            this.levelCallbacks = EntityStorageBinding.callbacksOf(this.level);
        }
        if (this.levelCallbacks != null) {
            this.deferredCallbacks.drain(this.levelCallbacks, this::callbackReady);
        }
    }

    // An entity belongs to at most one state, so it is only blocked if that state is in flight.
    // Testing the in-flight flag first skips the entity lookup for every idle region.
    private boolean callbackReady(Entity entity) {
        if (this.orphans.ownsWhileInFlight(entity)) {
            return false;
        }
        for (RegionTickState state : this.states.values()) {
            if (state.ownsWhileInFlight(entity)) {
                return false;
            }
        }
        Region region = this.regionizer.regionForChunkLong(entity.chunkPosition().toLong());
        return region == null || regionIdle(region.id());
    }

    public long serverTick() {
        return this.serverTick;
    }

    // Entities start ticking as soon as their chunk does, but the region for that chunk is only
    // created when queued topology applies, so they land here as orphans until then.
    private void rehomeOrphans() {
        if (this.orphans.entityCount() == 0) {
            return;
        }
        List<Entity> pending = new ArrayList<>(this.orphans.snapshot());
        this.orphans.clearSnapshot();
        for (Entity entity : pending) {
            RegionTickState target = stateForEntity(entity);
            if (target != this.orphans) {
                this.orphans.removeEntity(entity);
                target.addEntity(entity);
            }
        }
    }

    // Any drift is a bug in the incremental path, so it is repaired and counted.
    private void verify(boolean initialVerify) {
        long start = System.nanoTime();

        this.scratch.clear();
        EntityStorageBinding.copyTickingChunks(this.level, this.scratch);

        int drift = 0;
        for (LongIterator it = this.scratch.iterator(); it.hasNext(); ) {
            long pos = it.nextLong();
            if (!this.tickingChunks.contains(pos)) {
                this.regionizer.queueAddChunkLong(pos);
                drift++;
            }
        }
        for (LongIterator it = this.tickingChunks.iterator(); it.hasNext(); ) {
            long pos = it.nextLong();
            if (!this.scratch.contains(pos)) {
                this.regionizer.queueRemoveChunkLong(pos);
                drift++;
            }
        }

        if (drift > 0) {
            if (!initialVerify) {
                this.discrepancies += drift;
                LOGGER.warn(
                    "[{}] region index drifted from the chunk map by {} chunk(s); repaired. "
                        + "This means an entity-ticking transition was missed.",
                    this.levelKey, drift);
            }
            this.tickingChunks.clear();
            this.tickingChunks.addAll(this.scratch);
        }

        this.lastVerifyNanos = System.nanoTime() - start;
        this.verified = true;
        if (this.lastVerifyNanos > this.peakVerifyNanos) {
            this.peakVerifyNanos = this.lastVerifyNanos;
        }
    }

    private void verifyEntities() {
        int misplaced = 0;

        List<Entity> all = new ArrayList<>();
        for (RegionTickState state : this.states.values()) {
            all.addAll(state.snapshot());
            state.clearSnapshot();
        }
        all.addAll(this.orphans.snapshot());
        this.orphans.clearSnapshot();

        for (Entity entity : all) {
            RegionTickState expected = stateForEntity(entity);
            RegionTickState owner = findOwner(entity);
            if (owner != expected) {
                if (owner != null) {
                    owner.removeEntity(entity);
                }
                expected.addEntity(entity);
                misplaced++;
            }
        }

        if (misplaced > 0) {
            this.entityDiscrepancies += misplaced;
            LOGGER.warn("[{}] {} ticking entity(s) were in the wrong region; repaired. "
                    + "This means an entity lifecycle or section-change callback was missed.",
                this.levelKey, misplaced);
        }
        if (this.orphans.entityCount() > 0) {
            LOGGER.warn("[{}] {} ticking entity(s) belong to no region; they are ticked last",
                this.levelKey, this.orphans.entityCount());
        }
    }

    @Nullable
    public Region regionForChunk(ChunkPos pos) {
        return this.regionizer.regionForChunkLong(pos.toLong());
    }

    @Override
    public void onRegionCreated(Region region) {
        this.states.computeIfAbsent(region.id(), RegionTickState::new);
        if (Config.logRegionChanges) {
            LOGGER.info("[{}] region#{} created with {} section(s)",
                this.levelKey, region.id(), region.sectionCount());
        }
    }

    @Override
    public void onRegionsMerged(Region survivor, List<Region> merged) {
        RegionTickState target = this.states.computeIfAbsent(survivor.id(), RegionTickState::new);
        for (Region dead : merged) {
            RegionTickState state = this.states.get(dead.id());
            if (state != null) {
                target.absorb(state);
            }
        }
        if (Config.logRegionChanges) {
            LOGGER.info("[{}] region#{} absorbed {} region(s)", this.levelKey, survivor.id(), merged.size());
        }
    }

    @Override
    public void onRegionSplit(Region original, List<Region> splitOff) {
        for (Region fresh : splitOff) {
            this.states.computeIfAbsent(fresh.id(), RegionTickState::new);
        }

        RegionTickState source = this.states.get(original.id());
        rehomeSplitEntities(source);
        this.turns.split(original, splitOff, this.blockEntities::regionOf);

        if (Config.logRegionChanges) {
            LOGGER.info("[{}] region#{} split off {} region(s)", this.levelKey, original.id(), splitOff.size());
        }
    }

    private void rehomeSplitEntities(@Nullable RegionTickState source) {
        if (source != null && source.entityCount() > 0) {
            List<Entity> members = new ArrayList<>(source.snapshot());
            source.clearSnapshot();
            for (Entity entity : members) {
                RegionTickState target = stateForEntity(entity);
                if (target != source) {
                    source.removeEntity(entity);
                    target.addEntity(entity);
                }
            }
        }
    }

    // Normally already empty, since entities leave through onTickingEnd before their chunk
    // unloads; anything left would otherwise silently stop ticking.
    @Override
    public void onRegionDestroyed(Region region) {
        RegionTickState state = this.states.remove(region.id());
        if (state != null) {
            state.dropTurn();
        }
        if (state != null && state.entityCount() > 0) {
            this.orphans.absorb(state);
            LOGGER.warn("[{}] region#{} was destroyed holding {} ticking entity(s); "
                    + "moved to the orphan bucket so they keep ticking",
                this.levelKey, region.id(), this.orphans.entityCount());
        }
        if (Config.logRegionChanges) {
            LOGGER.info("[{}] region#{} destroyed", this.levelKey, region.id());
        }
    }
}
