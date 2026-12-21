package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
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
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;

// Status changes arrive incrementally from ChunkMapMixin. The periodic full verify is only a
// self-heal for missed transitions; it reads vanilla's entity-visibility map rather than ticket
// levels, which run ahead of asynchronous chunk promotion and demotion.
public final class LevelRegionIndex implements RegionizerListener {

    // Methods added to Level by LevelMixin.
    public interface RegionalLevelAccess {
        void tessellate$leasePos(BlockPos pos);
        void tessellate$runVanillaBlockEntityPass();
        Map<Integer, List<TickingBlockEntity>> tessellate$prepareRegionalBlockEntities(
            LevelRegionIndex index);
        void tessellate$tickRegionalBlockEntities(@Nullable Region region,
                                               List<TickingBlockEntity> tickers);
        void tessellate$finishRegionalBlockEntities();
    }

    // Methods added to ServerChunkCache by ServerChunkCacheMixin.
    public interface RegionalChunkAccess {
        void tessellate$prepareRegionalChunks(LevelRegionIndex index);
        RegionalChunkWork tessellate$regionalChunkWork();
        @Nullable ChunkAccess tessellate$getChunkForWorker(int x, int z, ChunkStatus status,
                                                           boolean load);
        /** An always-empty chunk of this level, for worker reads of positions with no chunk. */
        net.minecraft.world.level.chunk.EmptyLevelChunk tessellate$emptyChunk();
    }

    public record RegionalChunkWork(
        Consumer<RegionRun> tickRegion,
        Runnable tickUnowned,
        Consumer<Region> finishRegion,
        Runnable finishGlobal) {
    }

    // Values a surviving task must not reread from next tick's mutable region state.
    public record RegionRun(Region region, int divisor, int slice) {
        public boolean includes(int key) {
            return this.slice < 0 || Math.floorMod(key, this.divisor) == this.slice;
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
    private long lastBlockEntityGroupNanos;
    private int orphanBlockEntityCount;
    private int lastParallelRegions;
    private int lastSkippedRegions;
    private int lastThrottledRegions;
    private long serverTick;
    private long topologyVersion;
    private final List<ScheduledDrain> scheduledDrains = new ArrayList<>(2);
    private final RegionalBlockEvents blockEvents;
    private Runnable blockEventDrain;
    private boolean fullRegionTickExecuted;
    private static final ThreadLocal<Boolean> UNOWNED_TICK_PASS = new ThreadLocal<>();
    private final java.util.Set<String> unplaceableTickerTypes = new java.util.HashSet<>();
    // Regions touched by queued topology changes are not dispatched before the change applies.
    private final it.unimi.dsi.fastutil.ints.IntOpenHashSet topologyBlocked =
        new it.unimi.dsi.fastutil.ints.IntOpenHashSet();

    private record ScheduledDrain(IntConsumer body, int fullBudget) {
    }

    private record Claimed(RegionRun run, RegionTickState state) {
    }

    private record Claims(List<Claimed> regions, int skipped, int throttled) {
    }

    // Identity-keyed; see positionOf. Bounded by the number of live tickers.
    private final Reference2ObjectMap<TickingBlockEntity, BlockPos> tickerPositions =
        new Reference2ObjectOpenHashMap<>();

    public LevelRegionIndex(ServerLevel level) {
        this.level = level;
        this.levelKey = level.dimension().location().toString();
        this.regionizer = new Regionizer(Config.sectionShift, Config.mergeRadius, this);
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

    public void captureScheduledDrain(IntConsumer body, int fullBudget) {
        this.scheduledDrains.add(new ScheduledDrain(body, fullBudget));
    }

    public void captureBlockEventDrain(Runnable body) {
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
        Map<Integer, List<TickingBlockEntity>> blockEntities = tickEntityPhase
            ? levelAccess.tessellate$prepareRegionalBlockEntities(this)
            : Map.of();
        List<ScheduledDrain> drains = List.copyOf(this.scheduledDrains);
        Runnable eventDrain = this.blockEventDrain;

        List<Region> regions = new ArrayList<>(this.regionizer.regions());
        if (Config.asyncRegionLoops) {
            tickFullRegionsAsync(regions, drains, blockEntities, entityConsumer, tickEntityPhase,
                levelAccess, chunkWork, eventDrain);
            finishFullRegionTick(start);
            return;
        }
        RegionWorkers.awaitAsyncTasks();

        List<Runnable> tasks = prepareFullRegionTasks(regions, drains, blockEntities,
            entityConsumer, tickEntityPhase, levelAccess, chunkWork, eventDrain);

        List<Entity> orphanSnapshot = tickEntityPhase && this.orphans.entityCount() > 0
            ? this.orphans.snapshot()
            : List.of();

        RegionWorkers.runAllAndWait(tasks);

        tickUnownedRegionWork(drains, chunkWork, eventDrain);
        // Custom spawners are main-thread work. The chunk batch leases their player regions
        // before running them, so prior slow regions do not require a global barrier.
        chunkWork.finishGlobal().run();
        finishUnownedEntityPhase(orphanSnapshot, blockEntities, entityConsumer, tickEntityPhase,
            levelAccess);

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

    private List<Runnable> prepareFullRegionTasks(List<Region> regions,
            List<ScheduledDrain> drains, Map<Integer, List<TickingBlockEntity>> blockEntities,
            Consumer<Entity> entityConsumer, boolean tickEntityPhase,
            RegionalLevelAccess levelAccess, RegionalChunkWork chunkWork, Runnable eventDrain) {
        List<Runnable> tasks = new ArrayList<>(regions.size());
        int throttled = 0;
        for (Region region : regions) {
            RegionTickState state = this.states.computeIfAbsent(region.id(), RegionTickState::new);
            if (region.tickDivisor() > 1) {
                throttled++;
            }
            if (tickEntityPhase && state.entityCount() > 0) {
                state.snapshot();
            }
            RegionRun run = runFor(region);
            tasks.add(() -> tickFullRegion(run, state, drains,
                blockEntities.getOrDefault(region.id(), List.of()), entityConsumer,
                tickEntityPhase, levelAccess, chunkWork, eventDrain));
        }
        this.lastThrottledRegions = throttled;
        this.lastParallelRegions = tasks.size();
        this.lastSkippedRegions = 0;
        return tasks;
    }

    private void tickUnownedRegionWork(List<ScheduledDrain> drains, RegionalChunkWork chunkWork,
                                       Runnable eventDrain) {
        drainRegionWork(null);
        runUnownedScheduledDrains(drains);
        chunkWork.tickUnowned().run();
        if (eventDrain != null) {
            eventDrain.run();
        }
    }

    private void finishUnownedEntityPhase(List<Entity> orphanSnapshot,
            Map<Integer, List<TickingBlockEntity>> blockEntities, Consumer<Entity> entityConsumer,
            boolean tickEntityPhase, RegionalLevelAccess levelAccess) {
        if (!tickEntityPhase) {
            return;
        }
        tickOrphanEntities(orphanSnapshot, entityConsumer);
        this.orphans.clearSnapshot();
        levelAccess.tessellate$tickRegionalBlockEntities(null,
            blockEntities.getOrDefault(-1, List.of()));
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

    private void drainRegionWork(@Nullable Region region) {
        this.regionWork.drain(region, pos -> this.regionizer.regionForChunk(
            pos.getX() >> 4, pos.getZ() >> 4));
    }

    private void tickFullRegionsAsync(List<Region> regions, List<ScheduledDrain> drains,
                                      Map<Integer, List<TickingBlockEntity>> blockEntities,
                                      Consumer<Entity> entityConsumer, boolean tickEntityPhase,
                                      RegionalLevelAccess levelAccess,
                                      RegionalChunkWork chunkWork, Runnable eventDrain) {
        tickUnownedRegionWork(drains, chunkWork, eventDrain);
        chunkWork.finishGlobal().run();
        this.drainDeferredCallbacks();
        DeferredMainThreadWork.drain();

        List<Entity> orphanSnapshot = tickEntityPhase && this.orphans.entityCount() > 0
            ? new ArrayList<>(this.orphans.snapshot())
            : List.of();
        tickOrphanEntities(orphanSnapshot, entityConsumer);
        this.orphans.clearSnapshot();
        if (tickEntityPhase) {
            levelAccess.tessellate$tickRegionalBlockEntities(null,
                blockEntities.getOrDefault(-1, List.of()));
        }

        Claims claims = claimRegions(regions, tickEntityPhase);
        this.lastParallelRegions = claims.regions().size();
        this.lastSkippedRegions = claims.skipped();
        this.lastThrottledRegions = claims.throttled();

        submitClaimedRegions(claims.regions(), drains, blockEntities, entityConsumer,
            tickEntityPhase, levelAccess, chunkWork, eventDrain);
    }

    private Claims claimRegions(List<Region> regions, boolean tickEntityPhase) {
        List<Claimed> claimed = new ArrayList<>(regions.size());
        int skipped = 0;
        int throttled = 0;
        for (Region region : regions) {
            RegionTickState state = this.states.computeIfAbsent(region.id(), RegionTickState::new);
            if (region.tickDivisor() > 1) {
                throttled++;
            }
            if (this.topologyBlocked.contains(region.id()) || !state.tryClaim()) {
                skipped++;
                region.markSkipped();
                continue;
            }
            if (tickEntityPhase && state.entityCount() > 0) {
                state.snapshot();
            }
            claimed.add(new Claimed(runFor(region), state));
        }
        return new Claims(claimed, skipped, throttled);
    }

    private void submitClaimedRegions(List<Claimed> claimed, List<ScheduledDrain> drains,
            Map<Integer, List<TickingBlockEntity>> blockEntities,
            Consumer<Entity> entityConsumer, boolean tickEntityPhase,
            RegionalLevelAccess levelAccess, RegionalChunkWork chunkWork, Runnable eventDrain) {
        if (claimed.isEmpty()) {
            if (tickEntityPhase) {
                levelAccess.tessellate$finishRegionalBlockEntities();
            }
            return;
        }

        java.util.concurrent.atomic.AtomicInteger remaining = tickEntityPhase
            ? new java.util.concurrent.atomic.AtomicInteger(claimed.size())
            : null;
        for (int i = 0; i < claimed.size(); i++) {
            try {
                submitClaimedRegion(claimed.get(i), remaining, drains, blockEntities,
                    entityConsumer, tickEntityPhase, levelAccess, chunkWork, eventDrain);
            } catch (RuntimeException | Error failure) {
                // The failed item released its own claim. Release every claim that was never
                // submitted too, or a later lease on those regions would wait forever.
                claimed.subList(i + 1, claimed.size()).forEach(next -> next.state().release());
                throw failure;
            }
        }
    }

    private void submitClaimedRegion(Claimed item,
            java.util.concurrent.atomic.AtomicInteger remaining, List<ScheduledDrain> drains,
            Map<Integer, List<TickingBlockEntity>> blockEntities,
            Consumer<Entity> entityConsumer, boolean tickEntityPhase,
            RegionalLevelAccess levelAccess, RegionalChunkWork chunkWork, Runnable eventDrain) {
        Region region = item.run().region();
        try {
            RegionWorkers.submit(() -> {
                try {
                    tickFullRegion(item.run(), item.state(), drains,
                        blockEntities.getOrDefault(region.id(), List.of()), entityConsumer,
                        tickEntityPhase, levelAccess, chunkWork, eventDrain);
                } finally {
                    // Flush compat batches while still claimed; after release() the region's next
                    // tick could race the flush.
                    RegionWorkers.runTaskEndHooksNow();
                    item.state().release();
                    DeferredMainThreadWork.deferForRegion(
                        MainThreadBoundaries.Boundary.CHUNK_PLAYER_BROADCASTS,
                        this.levelKey, region.id(),
                        () -> chunkWork.finishRegion().accept(region));
                    finishAsyncBlockEntityPhase(remaining, region, levelAccess);
                }
            }, failure -> {
                RegionTracker.degradeToSerial("region#" + region.id()
                    + " threw on a worker thread: " + failure, failure);
                LOGGER.error("tessellate: region tick failed on a worker thread", failure);
            });
        } catch (RuntimeException | Error failure) {
            item.state().release();
            throw failure;
        }
    }

    private void finishAsyncBlockEntityPhase(java.util.concurrent.atomic.AtomicInteger remaining,
            Region region, RegionalLevelAccess levelAccess) {
        if (remaining != null && remaining.decrementAndGet() == 0) {
            DeferredMainThreadWork.deferForRegion(
                MainThreadBoundaries.Boundary.BLOCK_ENTITY_REGISTRATION,
                this.levelKey, region.id(), levelAccess::tessellate$finishRegionalBlockEntities);
        }
    }

    private RegionRun runFor(Region region) {
        int divisor = Math.max(1, region.tickDivisor());
        return new RegionRun(region, divisor, region.currentSlice());
    }

    private void tickFullRegion(RegionRun run, RegionTickState state,
                                List<ScheduledDrain> drains,
                                List<TickingBlockEntity> blockEntities,
                                Consumer<Entity> entityConsumer, boolean tickEntityPhase,
                                RegionalLevelAccess levelAccess,
                                RegionalChunkWork chunkWork, Runnable eventDrain) {
        Region region = run.region();
        region.recordExecutionThread(Thread.currentThread().getName(),
            RegionWorkers.currentWorkerIndex());
        RegionThreadContext.enter(region, this.levelKey);
        long regionStart = System.nanoTime();
        long nonBlockEntityNanos = 0L;
        try {
            drainRegionWork(region);
            for (ScheduledDrain drain : drains) {
                int budget = Math.max(1, drain.fullBudget() / run.divisor());
                drain.body().accept(budget);
            }
            chunkWork.tickRegion().accept(run);
            if (eventDrain != null) {
                eventDrain.run();
            }

            if (tickEntityPhase) {
                PhaseStats.measure(PhaseStats.Phase.ENTITIES, () -> {
                    for (Entity entity : state.currentSnapshot()) {
                        if (run.includes(entity.getId())) {
                            tickEntity(entity, entityConsumer);
                        }
                    }
                });
                nonBlockEntityNanos = System.nanoTime() - regionStart;
                levelAccess.tessellate$tickRegionalBlockEntities(region, blockEntities);
            }
        } finally {
            region.recordTick(nonBlockEntityNanos == 0L
                ? System.nanoTime() - regionStart
                : nonBlockEntityNanos);
            state.clearSnapshot();
            RegionThreadContext.exit();
        }
    }

    private void runUnownedScheduledDrains(List<ScheduledDrain> drains) {
        UNOWNED_TICK_PASS.set(Boolean.TRUE);
        try {
            for (ScheduledDrain drain : drains) {
                drain.body().accept(drain.fullBudget());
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
                    // Sliced by entity id: a stable, evenly spread key, so each entity ticks
                    // exactly once per divisor ticks regardless of list order.
                    if (slice >= 0 && !region.memberInSlice(entity.getId(), slice)) {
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
            int budget = Math.max(1, fullBudget / Math.max(1, region.tickDivisor()));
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
        for (ScheduledDrain drain : List.copyOf(this.scheduledDrains)) {
            runPerRegionThenUnbound(drain.body(), drain.fullBudget());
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

    // Only queues; tick() applies the queue so region identity is stable for a whole tick.
    public void onChunkStatusChange(long chunkPos, boolean entityTicking) {
        if (entityTicking) {
            // Only a change to the set of ticking sections is topology work. Chunks joining a
            // section that already ticks happen on every player chunk crossing, and blocking the
            // neighborhood for them made those regions skip ticks for nothing.
            if (this.tickingChunks.add(chunkPos) && this.regionizer.queueAddChunkLong(chunkPos)) {
                blockTopologyAround(chunkPos);
            }
        } else if (this.tickingChunks.contains(chunkPos)) {
            // Finish the current owner before unload can inspect or snapshot the chunk, then block
            // the region so the next tick cannot reclaim it before queued removal is applied.
            this.leaseChunk(chunkPos);
            if (this.tickingChunks.remove(chunkPos)
                && this.regionizer.queueRemoveChunkLong(chunkPos)) {
                blockTopologyAround(chunkPos);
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

    private void resetTickState() {
        // Only the region entity path sets this, so a stale value would misreport the vanilla path.
        this.lastEntityTickNanos = 0L;
        this.scheduledDrains.clear();
        this.blockEventDrain = null;
        this.fullRegionTickExecuted = false;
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
                    awaitBlockedTopology();
                    // The wait can make callbacks and handoffs ready. Replay them against the
                    // old ownership map before changing that map.
                    drainDeferredCallbacks();
                    DeferredMainThreadWork.drain();
                    long start = System.nanoTime();
                    this.regionizer.update();
                    this.topologyVersion++;
                    rehomeOrphans();
                    this.topologyBlocked.clear();
                    this.lastUpdateNanos = System.nanoTime() - start;
                });
        } else {
            this.lastUpdateNanos = 0L;
            // An add/remove pair can cancel in Regionizer's queue during one server tick. The
            // affected regions were already leased, and with no net topology work they may run.
            this.topologyBlocked.clear();
        }
    }

    private void updateRegionCosts() {
        for (Region region : this.regionizer.regions()) {
            // Must happen before any subsystem reads currentSlice() this tick.
            region.advanceSlice();
            // lastTickNanos covers only the slice that ran; scale it back to the whole region or
            // the throttle would immediately undo itself.
            region.updateCost(
                region.lastTickNanos() * region.tickDivisor(),
                region.lastBlockEntityNanos() * region.tickDivisor());
        }
    }

    // Waits for the one region owning this cell rather than a global barrier, so a slow region
    // only stalls main-thread operations that target it.
    public void leaseCell(long cell) {
        Region region = this.regionizer.regionForSection(cell);
        if (region == null) {
            return;
        }
        RegionTickState state = this.states.get(region.id());
        if (state != null) {
            state.awaitIdle();
        }
    }

    // Entity storage is written one cell beyond a region (an entity stepping into the buffer), so
    // a main-thread write must also wait for a region owning any neighbour. Without it, a write to
    // an unowned buffer cell raced the adjacent worker, and dropping an empty shard there could
    // orphan the section a worker was about to fill.
    public void leaseCellAndNeighbours(long cell) {
        int cellX = RegionSectionPos.x(cell);
        int cellZ = RegionSectionPos.z(cell);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                this.leaseCell(RegionSectionPos.pack(cellX + dx, cellZ + dz));
            }
        }
    }

    public void leaseChunk(long chunkPos) {
        this.leaseCell(RegionSectionPos.fromChunkLong(chunkPos, this.regionizer.sectionShift()));
    }

    public boolean regionIdle(int regionId) {
        RegionTickState state = this.states.get(regionId);
        return state == null || !state.isInFlight();
    }

    public boolean chunkIdle(long chunkPos) {
        Region region = this.regionizer.regionForChunkLong(chunkPos);
        return region == null || regionIdle(region.id());
    }

    public void awaitAllRegions() {
        for (RegionTickState state : this.states.values()) {
            state.awaitIdle();
        }
    }

    private void blockTopologyAround(long chunkPos) {
        // No waiting here: the caller may hold a vanilla lock a running region also needs. The
        // next tick waits in awaitBlockedTopology before applying the change.
        long cell = RegionSectionPos.fromChunkLong(chunkPos, this.regionizer.sectionShift());
        int x = RegionSectionPos.x(cell);
        int z = RegionSectionPos.z(cell);
        int radius = this.regionizer.mergeRadius();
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
        for (int regionId : this.topologyBlocked) {
            RegionTickState state = this.states.get(regionId);
            if (state != null) {
                state.awaitIdle();
            }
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
        if (state != null && state.isInFlight()) {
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

    // Rebuilt from the level's list every tick rather than tracked incrementally, so the level
    // list stays the single source of truth and nothing can drift.
    public void prepareBlockEntityTickers(List<TickingBlockEntity> tickers) {
        long start = System.nanoTime();

        Iterator<TickingBlockEntity> compacting = tickers.iterator();
        while (compacting.hasNext()) {
            TickingBlockEntity ticker = compacting.next();
            if (ticker.isRemoved()) {
                this.tickerPositions.remove(ticker);
                compacting.remove();
            }
        }

        for (RegionTickState state : this.states.values()) {
            state.clearBlockEntityBuffer();
        }
        this.orphans.clearBlockEntityBuffer();

        for (TickingBlockEntity ticker : tickers) {
            BlockPos pos = positionOf(ticker);
            if (pos == null) {
                // Unplaceable third-party tickers retain vanilla ordering in the orphan bucket.
                reportUnplaceableTicker(ticker);
                this.orphans.bufferBlockEntity(ticker);
                continue;
            }
            stateForPos(pos).bufferBlockEntity(ticker);
        }

        this.lastBlockEntityGroupNanos = System.nanoTime() - start;
        this.orphanBlockEntityCount = this.orphans.blockEntityCount();
    }

    // Copies block-entity membership so an async task never reads next tick's reused buffers.
    public Map<Integer, List<TickingBlockEntity>> snapshotBlockEntityTickers(
        List<TickingBlockEntity> tickers) {
        long start = System.nanoTime();
        tickers.removeIf(this::removeTickerIfRemoved);

        Int2ObjectOpenHashMap<List<TickingBlockEntity>> grouped = new Int2ObjectOpenHashMap<>();
        int orphanCount = groupBlockEntityTickers(tickers, grouped);
        // Reset only after grouping, which sizes the new lists from the previous counts.
        for (RegionTickState state : this.states.values()) {
            state.reportBlockEntityCount(0);
        }
        reportBlockEntityCounts(grouped);
        this.lastBlockEntityGroupNanos = System.nanoTime() - start;
        this.orphanBlockEntityCount = orphanCount;
        return grouped;
    }

    private boolean removeTickerIfRemoved(TickingBlockEntity ticker) {
        if (!ticker.isRemoved()) {
            return false;
        }
        this.tickerPositions.remove(ticker);
        return true;
    }

    // Tickers of one chunk sit next to each other in the list, so the chunk's region is
    // looked up once per run of them rather than once per block entity.
    private int groupBlockEntityTickers(List<TickingBlockEntity> tickers,
            Int2ObjectMap<List<TickingBlockEntity>> grouped) {
        int orphanCount = 0;
        long lastChunk = Long.MIN_VALUE;
        Region region = null;
        for (TickingBlockEntity ticker : tickers) {
            BlockPos pos = positionOf(ticker);
            if (pos == null) {
                reportUnplaceableTicker(ticker);
                blockEntityGroup(grouped, -1).add(ticker);
                orphanCount++;
                continue;
            }
            if (ChunkPos.asLong(pos) != lastChunk) {
                lastChunk = ChunkPos.asLong(pos);
                region = this.regionizer.regionForChunk(
                    SectionPos.blockToSectionCoord(pos.getX()),
                    SectionPos.blockToSectionCoord(pos.getZ()));
            }
            if (region == null) {
                blockEntityGroup(grouped, -1).add(ticker);
                orphanCount++;
            } else if (region.memberInSlice(pos.hashCode(), region.currentSlice())) {
                blockEntityGroup(grouped, region.id()).add(ticker);
            }
        }
        return orphanCount;
    }

    private List<TickingBlockEntity> blockEntityGroup(
            Int2ObjectMap<List<TickingBlockEntity>> grouped, int regionId) {
        List<TickingBlockEntity> group = grouped.get(regionId);
        if (group != null) {
            return group;
        }
        RegionTickState state = this.states.get(regionId);
        int previousSize = regionId < 0 ? this.orphanBlockEntityCount
            : state == null ? 0 : state.blockEntityCount();
        group = new ArrayList<>(previousSize);
        grouped.put(regionId, group);
        return group;
    }

    private void reportBlockEntityCounts(Map<Integer, List<TickingBlockEntity>> grouped) {
        for (Map.Entry<Integer, List<TickingBlockEntity>> entry : grouped.entrySet()) {
            if (entry.getKey() >= 0) {
                this.states.computeIfAbsent(entry.getKey(), RegionTickState::new)
                    .reportBlockEntityCount(entry.getValue().size());
            }
        }
    }

    public Iterator<TickingBlockEntity> orderBlockEntityTickers(List<TickingBlockEntity> tickers) {
        prepareBlockEntityTickers(tickers);

        List<Region> regionOrder = new ArrayList<>(this.states.size() + 1);
        List<List<TickingBlockEntity>> buffers = new ArrayList<>(this.states.size() + 1);
        for (Region region : this.regionizer.regions()) {
            RegionTickState state = this.states.get(region.id());
            if (state == null) {
                continue;
            }
            regionOrder.add(region);
            int slice = region.currentSlice();
            buffers.add(slice < 0 ? state.blockEntityBuffer() : state.sliceBlockEntities(region, slice));
        }
        regionOrder.add(null);
        buffers.add(this.orphans.blockEntityBuffer());

        return new RegionOrderedTickers(tickers, regionOrder, buffers, this.tickerPositions::remove);
    }

    // Lithium's sleeping block entities rebind to a delegate whose getPos() returns null. Block
    // entities never move, so the position seen while the ticker was awake stays valid.
    @Nullable
    private BlockPos positionOf(TickingBlockEntity ticker) {
        BlockPos pos = ticker.getPos();
        if (pos != null) {
            this.tickerPositions.putIfAbsent(ticker, pos);
            return pos;
        }
        return this.tickerPositions.get(ticker);
    }

    private void reportUnplaceableTicker(TickingBlockEntity ticker) {
        String type = ticker.getClass().getName();
        if (this.unplaceableTickerTypes.add(type)) {
            LOGGER.warn("[{}] block entity ticker {} reports a null position "
                    + "(type '{}', removed={}); it cannot be assigned to a region and will be "
                    + "ticked last. Regional attribution for it is unavailable.",
                this.levelKey, type, safeType(ticker), ticker.isRemoved());
        }
    }

    private static String safeType(TickingBlockEntity ticker) {
        try {
            return ticker.getType();
        } catch (RuntimeException e) {
            return "<threw " + e.getClass().getSimpleName() + ">";
        }
    }

    private RegionTickState stateForPos(BlockPos pos) {
        Region region = this.regionizer.regionForChunk(
            SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
        if (region == null) {
            return this.orphans;
        }
        return this.states.computeIfAbsent(region.id(), RegionTickState::new);
    }

    public long lastBlockEntityGroupNanos() {
        return this.lastBlockEntityGroupNanos;
    }

    public int orphanBlockEntityCount() {
        return this.orphanBlockEntityCount;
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

        if (Config.logRegionChanges) {
            LOGGER.info("[{}] region#{} split off {} region(s)", this.levelKey, original.id(), splitOff.size());
        }
    }

    // Normally already empty, since entities leave through onTickingEnd before their chunk
    // unloads; anything left would otherwise silently stop ticking.
    @Override
    public void onRegionDestroyed(Region region) {
        RegionTickState state = this.states.remove(region.id());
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
