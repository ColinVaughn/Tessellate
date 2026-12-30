package org.texboobcat.tessellate.mixin;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.Util;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.slf4j.Logger;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.compat.servercore.PendingBroadcasts;
import org.texboobcat.tessellate.PlatformHooks;
import org.texboobcat.tessellate.guard.RegionThreadContext;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.LevelScans;
import org.texboobcat.tessellate.region.MobCensus;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.MissingChunks;
import org.texboobcat.tessellate.region.ParallelNaturalSpawner;
import org.texboobcat.tessellate.region.PhaseStats;
import org.texboobcat.tessellate.region.Region;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;
import org.texboobcat.tessellate.region.TickingChunkSet;
import org.texboobcat.tessellate.region.TickingChunks;
import org.texboobcat.tessellate.region.WorkCursor;
import org.texboobcat.tessellate.region.MainThreadCalls;
import org.texboobcat.tessellate.region.WorkerChunkCache;
import org.texboobcat.tessellate.region.WorkerChunkResolvers;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javax.annotation.Nullable;

// Region workers read loaded chunks from ChunkMap's volatile snapshot because vanilla getChunk
// blocks on the main thread. After a miss, the main thread loads the chunk; see MainThreadCalls.
@Mixin(ServerChunkCache.class)
public abstract class ServerChunkCacheMixin implements LevelRegionIndex.RegionalChunkAccess {

    @Unique
    private static final Logger TESSELLATE$LOGGER = LogUtils.getLogger();

    @Shadow
    @Final
    public ChunkMap chunkMap;

    @Shadow
    @Final
    public ServerLevel level;

    @Shadow
    @Final
    private DistanceManager distanceManager;

    @Shadow
    private long lastInhabitedUpdate;

    @Shadow
    private boolean spawnEnemies;

    @Shadow
    private boolean spawnFriendlies;

    @Shadow
    @Nullable
    private NaturalSpawner.SpawnState lastSpawnState;

    // Not ChunkMap's: mods with chunks of their own, such as Sable's plot chunks, hook this one, and
    // with C2ME ChunkMap's knows only C2ME's chunks.
    @Shadow
    @Nullable
    private ChunkHolder getVisibleChunkIfPresent(long chunkPos) {
        throw new AssertionError();
    }

    @Unique
    private LevelRegionIndex.RegionalChunkWork tessellate$regionalChunkWork =
        new LevelRegionIndex.RegionalChunkWork(run -> () -> true, () -> { },
            region -> { }, () -> { });

    @Unique
    @Nullable
    private PendingBroadcasts<ChunkHolder> tessellate$pendingBroadcasts;

    @Unique
    private static final int TESSELLATE$WALK_TICKS = 20;

    @Unique
    @Nullable
    private Iterator<ChunkHolder> tessellate$holderWalk;

    @Unique
    private boolean tessellate$walkEveryTick;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$sharePendingBroadcasts(CallbackInfo ci) {
        this.tessellate$pendingBroadcasts =
            PendingBroadcasts.install(this, ServerChunkCache.class);
    }

    @Inject(method = "tickChunks", at = @At("HEAD"), cancellable = true)
    private void tessellate$replaceWithRegionalChunkTick(CallbackInfo ci) {
        LevelRegionIndex index = RegionTracker.index(this.level);
        if (index == null || !index.usesFullRegionTick()) {
            return;
        }
        tessellate$prepareRegionalChunks(index);
        ci.cancel();
    }

    @Override
    public void tessellate$prepareRegionalChunks(LevelRegionIndex index) {
        if (this.tessellate$pendingBroadcasts != null) {
            // Keep loaded chunks that do not tick now: they hold their changes until they do.
            this.tessellate$pendingBroadcasts.removeIf(holder -> holder.getFullChunkFuture()
                .getNow(ChunkHolder.UNLOADED_LEVEL_CHUNK).orElse(null) == null);
        }
        long gameTime = this.level.getGameTime();
        long inhabitedDelta = gameTime - this.lastInhabitedUpdate;
        this.lastInhabitedUpdate = gameTime;

        boolean chunksRunNormally = !this.level.isDebug()
            && this.level.tickRateManager().runsNormally();
        Map<Integer, List<LevelChunk>> regional = new HashMap<>();
        List<LevelChunk> unowned = new ArrayList<>();
        LongSet eligibleChunks = new LongOpenHashSet();
        int spawnableChunks = chunksRunNormally
            ? this.distanceManager.getNaturalSpawnChunkCount()
            : 0;
        ParallelNaturalSpawner.Players players =
            chunksRunNormally && tessellate$canRunParallelSpawning(spawnableChunks)
                ? new ParallelNaturalSpawner.Players(this.level)
                : null;
        MobCensus census = tessellate$scanLevel(index, regional, unowned, eligibleChunks,
            chunksRunNormally, spawnableChunks, players);
        int randomTickSpeed = this.level.getGameRules().getInt(GameRules.RULE_RANDOMTICKING);
        boolean periodicSpawnTick = this.level.getLevelData().getGameTime() % 400L == 0L;

        NaturalSpawner.SpawnState spawnState = null;
        boolean parallelSpawnAttempted = false;
        if (census != null) {
            spawnState = census.result();
            this.lastSpawnState = spawnState;

            if (players != null) {
                parallelSpawnAttempted = true;
                ParallelNaturalSpawner.State parallelState = tessellate$newParallelSpawnState(
                    spawnableChunks, spawnState, census, players);
                if (parallelState == null) {
                    tessellate$finishChunkFallback(regional, unowned, index, spawnState,
                        eligibleChunks, inhabitedDelta, randomTickSpeed, periodicSpawnTick, true);
                    return;
                }
                if (!tessellate$runParallelNaturalSpawning(index, regional, unowned, spawnState,
                    parallelState, eligibleChunks, periodicSpawnTick)) {
                    tessellate$finishChunkFallback(regional, unowned, index, spawnState,
                        eligibleChunks, inhabitedDelta, randomTickSpeed, periodicSpawnTick, false);
                    return;
                }
            }
        }

        NaturalSpawner.SpawnState capturedSpawnState = spawnState;
        boolean spawnInChunkWork = !parallelSpawnAttempted;
        this.tessellate$regionalChunkWork = new LevelRegionIndex.RegionalChunkWork(
            run -> tessellate$chunkStep(
                regional.getOrDefault(run.region().id(), List.of()), run, capturedSpawnState,
                eligibleChunks, inhabitedDelta, chunksRunNormally, randomTickSpeed,
                periodicSpawnTick,
                spawnInChunkWork),
            () -> tessellate$chunkStep(unowned, null, capturedSpawnState,
                eligibleChunks, inhabitedDelta, chunksRunNormally, randomTickSpeed,
                periodicSpawnTick,
                spawnInChunkWork).getAsBoolean(),
            region -> tessellate$broadcast(regional.getOrDefault(region.id(), List.of()),
                MainThreadBoundaries.source(index.levelKey(), region.id())),
            () -> tessellate$finishGlobalChunkWork(index, unowned, chunksRunNormally));
    }

    // Finds ticking chunks and counts mobs. Both read the whole level while most workers are idle,
    // so the work is shared with them. Null if no mobs are to be counted.
    @Unique
    @Nullable
    private MobCensus tessellate$scanLevel(LevelRegionIndex index,
            Map<Integer, List<LevelChunk>> regional, List<LevelChunk> unowned,
            LongSet eligibleChunks, boolean chunksRunNormally, int spawnableChunks,
            @Nullable ParallelNaturalSpawner.Players players) {
        TickingChunkSet set = ((TickingChunkSet.Access) this.chunkMap).tessellate$tickingChunks();
        tessellate$findUnannounced(set);
        List<Entity> entities = new ArrayList<>();
        if (chunksRunNormally) {
            this.level.getAllEntities().forEach(entities::add);
        }

        TickingChunks ticking;
        MobCensus census;
        int most = LevelScans.mostParts();
        while (true) {
            ticking = new TickingChunks(set, most, this::getVisibleChunkIfPresent);
            census = chunksRunNormally
                ? tessellate$newCensus(
                    LevelScans.parts(entities, LevelScans.SMALLEST_PART, most),
                    spawnableChunks, players)
                : null;
            List<Runnable> scans = new ArrayList<>(ticking.parts());
            if (census != null) {
                scans.addAll(census.parts());
            }
            if (LevelScans.run(scans, 2)) {
                break;
            }
            most = 1;
        }
        tessellate$sortTicking(ticking, set, index, regional, unowned, eligibleChunks,
            chunksRunNormally);
        return census;
    }

    @Unique
    private void tessellate$sortTicking(TickingChunks ticking, TickingChunkSet set,
            LevelRegionIndex index, Map<Integer, List<LevelChunk>> regional,
            List<LevelChunk> unowned, LongSet eligibleChunks, boolean chunksRunNormally) {
        boolean debug = this.level.isDebug();
        ticking.forEach(set, (chunk, pos) -> {
            if (debug) {
                return;
            }
            Region region = index.regionForChunk(pos);
            if (region == null) {
                unowned.add(chunk);
            } else {
                regional.computeIfAbsent(region.id(), ignored -> new ArrayList<>()).add(chunk);
            }
            if (chunksRunNormally && tessellate$isSpawnEligible(pos)) {
                eligibleChunks.add(pos.toLong());
            }
        });
    }

    // Another mod's chunk loading may not report chunks that start to tick, so this checks all
    // loaded chunks over the course of a second. Once it finds an unreported one, it checks all of
    // them every tick, as vanilla does: a chunk found late also sends its block changes late.
    @Unique
    private void tessellate$findUnannounced(TickingChunkSet set) {
        try {
            if (this.tessellate$walkEveryTick || this.tessellate$holderWalk == null
                || !this.tessellate$holderWalk.hasNext()) {
                this.tessellate$holderWalk =
                    ((ChunkMapInvoker) this.chunkMap).tessellate$getChunks().iterator();
            }
            Iterator<ChunkHolder> walk = this.tessellate$holderWalk;
            int left = this.chunkMap.size() / TESSELLATE$WALK_TICKS + 1;
            while (walk.hasNext() && (left-- > 0 || this.tessellate$walkEveryTick)) {
                ChunkHolder holder = walk.next();
                tessellate$noteTicking(set, holder);
            }
        } catch (RuntimeException changedMeanwhile) {
            // Vanilla replaces its map of loaded chunks instead of changing it, but another mod's
            // may change.
            this.tessellate$holderWalk = null;
        }
    }

    @Unique
    private void tessellate$noteTicking(TickingChunkSet set, ChunkHolder holder) {
        if (holder.getTickingChunk() != null && set.changed(holder.getPos().toLong(), true)
            && !this.tessellate$walkEveryTick) {
            this.tessellate$walkEveryTick = true;
            TESSELLATE$LOGGER.info("tessellate: chunks of {} start to tick unannounced, as with "
                + "another mod's chunk loading; looking at every loaded chunk in each tick",
                this.level.dimension().location());
        }
    }

    @Override
    public boolean tessellate$chunksAnnounceTicking() {
        return !this.tessellate$walkEveryTick;
    }

    @Unique
    private MobCensus tessellate$newCensus(List<List<Entity>> entities, int spawnableChunks,
            @Nullable ParallelNaturalSpawner.Players players) {
        return new MobCensus(entities,
            (some, chunks, caps) -> NaturalSpawner.createState(spawnableChunks, some, chunks, caps),
            this.chunkMap, this::tessellate$getFullChunk, players);
    }

    @Override
    public NaturalSpawner.SpawnState tessellate$countMobs(int parts) {
        List<Entity> entities = new ArrayList<>();
        this.level.getAllEntities().forEach(entities::add);
        MobCensus census = tessellate$newCensus(LevelScans.parts(entities, 1, parts),
            this.distanceManager.getNaturalSpawnChunkCount(),
            new ParallelNaturalSpawner.Players(this.level));
        RegionWorkers.runAllAndWait(census.parts());
        if (!census.isComplete()) {
            throw new IllegalStateException("the parts did not note every counted entity");
        }
        return census.result();
    }

    @Unique
    private boolean tessellate$isSpawnEligible(ChunkPos pos) {
        return this.level.isNaturalSpawningAllowed(pos)
            && ((ChunkMapInvoker) this.chunkMap).tessellate$anyPlayerCloseEnoughForSpawning(pos)
            || PlatformHooks.shouldForceTicks(this.level, this.distanceManager, pos.toLong());
    }

    @Unique
    private boolean tessellate$canRunParallelSpawning(int spawnableChunks) {
        return Config.parallelNaturalSpawning && ParallelNaturalSpawner.parallelAllowed()
            && this.level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)
            && spawnableChunks > 0 && (this.spawnEnemies || this.spawnFriendlies);
    }

    @Unique
    @Nullable
    private ParallelNaturalSpawner.State tessellate$newParallelSpawnState(int spawnableChunks,
            NaturalSpawner.SpawnState spawnState, MobCensus census,
            ParallelNaturalSpawner.Players players) {
        if (!census.isComplete()) {
            ParallelNaturalSpawner.degradeToSerial("incomplete_mob_count",
                "another mod changes how vanilla counts the mobs of a level");
            return null;
        }
        try {
            return new ParallelNaturalSpawner.State(spawnableChunks,
                spawnState.getMobCategoryCounts(), players, census,
                this::tessellate$getFullChunk);
        } catch (Throwable failure) {
            ParallelNaturalSpawner.failed();
            ParallelNaturalSpawner.degradeToSerial(
                "natural-spawn snapshot failed: " + failure, failure);
            TESSELLATE$LOGGER.error("tessellate: natural-spawn snapshot failed", failure);
            return null;
        }
    }

    @Unique
    private void tessellate$finishGlobalChunkWork(LevelRegionIndex index, List<LevelChunk> unowned,
                                                boolean chunksRunNormally) {
        if (chunksRunNormally
            && this.level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)) {
            MainThreadBoundaries.measure(MainThreadBoundaries.Boundary.CUSTOM_SPAWNERS,
                MainThreadBoundaries.globalSource(index.levelKey()), () -> {
                    for (net.minecraft.server.level.ServerPlayer player : this.level.players()) {
                        index.leaseChunk(player.chunkPosition().toLong());
                    }
                    this.level.tickCustomSpawners(this.spawnEnemies, this.spawnFriendlies);
                });
        }
        tessellate$broadcast(unowned, MainThreadBoundaries.source(index.levelKey(), -1));
    }

    @Override
    public LevelRegionIndex.RegionalChunkWork tessellate$regionalChunkWork() {
        return this.tessellate$regionalChunkWork;
    }

    // Ticks the chunks when it is run; see RegionalChunkWork.tickRegion.
    @Unique
    private BooleanSupplier tessellate$chunkStep(List<LevelChunk> source,
                                               @Nullable LevelRegionIndex.RegionRun run,
                                               NaturalSpawner.SpawnState spawnState,
                                               LongSet eligibleChunks, long inhabitedDelta,
                                               boolean chunksRunNormally, int randomTickSpeed,
                                               boolean periodicSpawnTick, boolean spawnMobs) {
        if (!chunksRunNormally || source.isEmpty()) {
            return () -> true;
        }

        WorkCursor<LevelChunk> chunks = new WorkCursor<>(() -> {
            List<LevelChunk> due = tessellate$filterTickChunks(source, run);
            Util.shuffle(due, this.level.random);
            return due;
        });
        return () -> {
            boolean mobSpawning =
                this.level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING);
            return chunks.advance(chunk -> {
                if (tessellate$stillTicksIn(run, chunk)) {
                    tessellate$tickChunk(chunk, spawnState, eligibleChunks, inhabitedDelta,
                        randomTickSpeed, periodicSpawnTick, spawnMobs, mobSpawning);
                }
            });
        };
    }

    // A region that had to stop goes on in a later tick. By then the chunk may be unloaded, or in
    // another region.
    @Unique
    private boolean tessellate$stillTicksIn(@Nullable LevelRegionIndex.RegionRun run,
                                          LevelChunk chunk) {
        if (run == null) {
            return true;
        }
        long pos = chunk.getPos().toLong();
        ChunkHolder holder = this.getVisibleChunkIfPresent(pos);
        return holder != null && holder.getTickingChunk() == chunk
            && run.region().ownsChunkLong(pos);
    }

    @Unique
    private List<LevelChunk> tessellate$filterTickChunks(List<LevelChunk> source,
                                                       @Nullable LevelRegionIndex.RegionRun run) {
        if (run == null || run.slice() < 0) {
            return source;
        }
        List<LevelChunk> chunks = new ArrayList<>(source.size());
        for (LevelChunk chunk : source) {
            if (run.includes(Long.hashCode(chunk.getPos().toLong()))) {
                chunks.add(chunk);
            }
        }
        return chunks;
    }

    @Unique
    private void tessellate$tickChunk(LevelChunk chunk, NaturalSpawner.SpawnState spawnState,
            LongSet eligibleChunks, long inhabitedDelta, int randomTickSpeed,
            boolean periodicSpawnTick, boolean spawnMobs, boolean mobSpawning) {
        ChunkPos pos = chunk.getPos();
        if (!eligibleChunks.contains(pos.toLong())) {
            return;
        }
        chunk.incrementInhabitedTime(inhabitedDelta);
        tessellate$spawnMobs(chunk, pos, spawnState, periodicSpawnTick, spawnMobs, mobSpawning);
        if (this.level.shouldTickBlocksAt(pos.toLong())) {
            PhaseStats.measure(PhaseStats.Phase.CHUNK_TICKS,
                () -> this.level.tickChunk(chunk, randomTickSpeed));
        }
    }

    @Unique
    private void tessellate$spawnMobs(LevelChunk chunk, ChunkPos pos,
            NaturalSpawner.SpawnState spawnState, boolean periodicSpawnTick,
            boolean spawnMobs, boolean mobSpawning) {
        if (!spawnMobs || !mobSpawning || spawnState == null
            || !(this.spawnEnemies || this.spawnFriendlies)
            || !this.level.getWorldBorder().isWithinBounds(pos)) {
            return;
        }
        if (RegionWorkers.isWorkerThread()) {
            DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.NATURAL_SPAWN_COMMITS,
                () -> tessellate$spawnForChunk(chunk, spawnState, periodicSpawnTick));
        } else {
            tessellate$spawnForChunk(chunk, spawnState, periodicSpawnTick);
        }
    }

    @Unique
    private boolean tessellate$runParallelNaturalSpawning(LevelRegionIndex index,
            Map<Integer, List<LevelChunk>> regional, List<LevelChunk> unowned,
            NaturalSpawner.SpawnState spawnState, ParallelNaturalSpawner.State parallelState,
            LongSet eligibleChunks, boolean periodicSpawnTick) {
        Queue<Throwable> failures = new ConcurrentLinkedQueue<>();
        List<Runnable> tasks = new ArrayList<>();
        tessellate$addSpawnTasks(index, regional, spawnState, parallelState, eligibleChunks,
            periodicSpawnTick, failures, tasks);

        tessellate$spawnUnowned(unowned, spawnState, parallelState, eligibleChunks,
            periodicSpawnTick, failures);
        RegionWorkers.runAllAndWait(tasks);
        DeferredMainThreadWork.drain();

        return tessellate$parallelSpawningSucceeded(failures);
    }

    @Unique
    private void tessellate$addSpawnTasks(LevelRegionIndex index,
            Map<Integer, List<LevelChunk>> regional, NaturalSpawner.SpawnState spawnState,
            ParallelNaturalSpawner.State parallelState, LongSet eligibleChunks,
            boolean periodicSpawnTick, Queue<Throwable> failures, List<Runnable> tasks) {
        for (Region region : index.regionizer().regions()) {
            if (!index.regionIdle(region.id()) || !index.startedLastPass(region.id())) {
                continue;
            }
            int slice = region.currentSlice();
            List<LevelChunk> chunks = tessellate$spawnChunks(
                regional.getOrDefault(region.id(), List.of()), region, slice, eligibleChunks);
            if (chunks.isEmpty()) {
                continue;
            }
            tasks.add(tessellate$spawnTask(region, index.levelKey(), chunks, spawnState,
                parallelState, periodicSpawnTick, failures));
        }
    }

    @Unique
    private Runnable tessellate$spawnTask(Region region, String levelKey, List<LevelChunk> chunks,
            NaturalSpawner.SpawnState spawnState, ParallelNaturalSpawner.State parallelState,
            boolean periodicSpawnTick, Queue<Throwable> failures) {
        return () -> {
            RegionThreadContext.enter(region, levelKey);
            try {
                for (LevelChunk chunk : chunks) {
                    tessellate$spawnForChunkParallel(chunk, spawnState, parallelState,
                        periodicSpawnTick);
                }
            } catch (Throwable failure) {
                ParallelNaturalSpawner.failed();
                failures.add(failure);
            } finally {
                RegionThreadContext.exit();
            }
        };
    }

    @Unique
    private void tessellate$spawnUnowned(List<LevelChunk> unowned,
            NaturalSpawner.SpawnState spawnState, ParallelNaturalSpawner.State parallelState,
            LongSet eligibleChunks, boolean periodicSpawnTick, Queue<Throwable> failures) {
        try {
            for (LevelChunk chunk : tessellate$spawnChunks(unowned, null, -1, eligibleChunks)) {
                tessellate$spawnForChunkParallel(chunk, spawnState, parallelState,
                    periodicSpawnTick);
            }
        } catch (Throwable failure) {
            ParallelNaturalSpawner.failed();
            failures.add(failure);
        }
    }

    @Unique
    private boolean tessellate$parallelSpawningSucceeded(Queue<Throwable> failures) {
        if (failures.isEmpty() && RegionTracker.parallelAllowed()
            && ParallelNaturalSpawner.parallelAllowed()) {
            return true;
        }
        Throwable first = failures.peek();
        if (first != null) {
            ParallelNaturalSpawner.degradeToSerial(
                "natural spawning failed on a worker: " + first, first);
            TESSELLATE$LOGGER.error("tessellate: parallel natural spawning failed", first);
        }
        return false;
    }

    @Unique
    private List<LevelChunk> tessellate$spawnChunks(List<LevelChunk> source,
                                                  @Nullable Region region, int slice,
                                                  LongSet eligibleChunks) {
        List<LevelChunk> chunks = new ArrayList<>(source.size());
        for (LevelChunk chunk : source) {
            ChunkPos pos = chunk.getPos();
            if ((region == null || region.memberInSlice(
                    Long.hashCode(pos.toLong()), slice))
                && eligibleChunks.contains(pos.toLong())
                && this.level.getWorldBorder().isWithinBounds(pos)) {
                chunks.add(chunk);
            }
        }
        Util.shuffle(chunks, this.level.random);
        return chunks;
    }

    @Unique
    private void tessellate$spawnForChunkParallel(LevelChunk chunk,
                                                NaturalSpawner.SpawnState spawnState,
                                                ParallelNaturalSpawner.State parallelState,
                                                boolean periodicSpawnTick) {
        ParallelNaturalSpawner.run(parallelState,
            () -> tessellate$spawnForChunk(chunk, spawnState, periodicSpawnTick));
    }

    @Unique
    private void tessellate$finishChunkFallback(Map<Integer, List<LevelChunk>> regional,
            List<LevelChunk> unowned, LevelRegionIndex index,
            NaturalSpawner.SpawnState spawnState, LongSet eligibleChunks,
            long inhabitedDelta, int randomTickSpeed, boolean periodicSpawnTick,
            boolean spawnMobs) {
        // These regions' chunks tick on this thread now; a still-running async task must finish.
        RegionWorkers.awaitAsyncTasks();
        for (Region region : index.regionizer().regions()) {
            LevelRegionIndex.RegionRun run = LevelRegionIndex.runFor(region);
            tessellate$chunkStep(regional.getOrDefault(region.id(), List.of()), run, spawnState,
                eligibleChunks, inhabitedDelta, true, randomTickSpeed, periodicSpawnTick,
                spawnMobs).getAsBoolean();
            tessellate$broadcast(regional.getOrDefault(region.id(), List.of()),
                MainThreadBoundaries.source(index.levelKey(), region.id()));
        }
        tessellate$chunkStep(unowned, null, spawnState, eligibleChunks, inhabitedDelta, true,
            randomTickSpeed, periodicSpawnTick, spawnMobs).getAsBoolean();
        if (this.level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)) {
            MainThreadBoundaries.measure(MainThreadBoundaries.Boundary.CUSTOM_SPAWNERS,
                MainThreadBoundaries.globalSource(index.levelKey()),
                () -> this.level.tickCustomSpawners(
                    this.spawnEnemies, this.spawnFriendlies));
        }
        tessellate$broadcast(unowned, MainThreadBoundaries.source(index.levelKey(), -1));
        if (!RegionTracker.parallelAllowed()) {
            index.drainCapturedScheduledFallback();
        }
        this.tessellate$regionalChunkWork = new LevelRegionIndex.RegionalChunkWork(
            run -> () -> true, () -> { }, region -> { }, () -> { });
    }

    @Unique
    private void tessellate$spawnForChunk(LevelChunk chunk, NaturalSpawner.SpawnState spawnState,
                                       boolean periodicSpawnTick) {
        PhaseStats.measure(PhaseStats.Phase.NATURAL_SPAWNING,
            () -> NaturalSpawner.spawnForChunk(this.level, chunk, spawnState,
                this.spawnFriendlies, this.spawnEnemies, periodicSpawnTick));
    }

    @Unique
    private void tessellate$getFullChunk(long chunkPos, Consumer<LevelChunk> consumer) {
        ChunkHolder holder = this.getVisibleChunkIfPresent(chunkPos);
        if (holder != null) {
            holder.getFullChunkFuture().getNow(ChunkHolder.UNLOADED_LEVEL_CHUNK).ifSuccess(consumer);
        }
    }

    @Unique
    @Nullable
    private LevelChunk tessellate$getFullChunk(long chunkPos) {
        ChunkHolder holder = this.getVisibleChunkIfPresent(chunkPos);
        if (holder == null) {
            return null;
        }
        return holder.getFullChunkFuture().getNow(ChunkHolder.UNLOADED_LEVEL_CHUNK)
            .orElse(null);
    }

    private void tessellate$broadcast(List<LevelChunk> chunks, String source) {
        MainThreadBoundaries.measure(
            MainThreadBoundaries.Boundary.CHUNK_PLAYER_BROADCASTS, source, () -> {
                for (LevelChunk chunk : chunks) {
                    ChunkHolder holder = this.getVisibleChunkIfPresent(
                        chunk.getPos().toLong());
                    if (holder != null) {
                        if (this.tessellate$pendingBroadcasts != null) {
                            this.tessellate$pendingBroadcasts.remove(holder);
                        }
                        holder.broadcastChanges(chunk);
                    }
                }
            }
        );
    }

    @Inject(
        method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)"
            + "Lnet/minecraft/world/level/chunk/ChunkAccess;",
        at = @At("HEAD"),
        cancellable = true)
    private void tessellate$workerChunkRead(int x, int z, ChunkStatus status, boolean load,
                                         CallbackInfoReturnable<ChunkAccess> cir) {
        if (!RegionWorkers.isWorkerThread()) {
            return;
        }

        cir.setReturnValue(tessellate$getChunkForWorker(x, z, status, load));
    }

    // A player that spectates an entity moves with it in its own tick. This changes chunk tickets.
    @Inject(method = "move", at = @At("HEAD"), cancellable = true)
    private void tessellate$movePlayerOnMain(ServerPlayer player, CallbackInfo ci) {
        if (RegionWorkers.isWorkerThread()) {
            DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.ENTITY_LIFECYCLE,
                () -> ((ServerChunkCache) (Object) this).move(player));
            ci.cancel();
        }
    }

    // Vanilla rejects every off-thread getChunkNow call before checking loaded chunks. A resolver
    // may answer with an empty chunk where it owns a position with no chunk, as getChunk does;
    // getChunkNow reports no chunk there, as it does on the main thread.
    @Inject(method = "getChunkNow", at = @At("HEAD"), cancellable = true)
    private void tessellate$workerChunkNow(int x, int z,
            CallbackInfoReturnable<LevelChunk> cir) {
        if (!RegionWorkers.isWorkerThread()) {
            return;
        }
        ChunkAccess chunk = tessellate$getChunkForWorker(x, z, ChunkStatus.FULL, false);
        cir.setReturnValue(chunk instanceof LevelChunk levelChunk
            && !(chunk instanceof EmptyLevelChunk) ? levelChunk : null);
    }

    // Vanilla answers as soon as the chunk has a ticket, and then waits for the chunk when it is
    // read, which a worker cannot do.
    @Inject(method = "hasChunk", at = @At("HEAD"), cancellable = true)
    private void tessellate$workerHasChunk(int x, int z, CallbackInfoReturnable<Boolean> cir) {
        if (RegionWorkers.isWorkerThread()) {
            ChunkAccess chunk = tessellate$getChunkForWorker(x, z, ChunkStatus.FULL, false);
            cir.setReturnValue(chunk != null && !(chunk instanceof EmptyLevelChunk));
        }
    }

    // The future API otherwise queues getChunkFutureMainThread, which can re-enter
    // DistanceManager while the server thread is already draining its priority graph.
    @Inject(method = "getChunkFuture", at = @At("HEAD"), cancellable = true)
    private void tessellate$workerChunkFuture(int x, int z, ChunkStatus status, boolean load,
            CallbackInfoReturnable<CompletableFuture<ChunkResult<ChunkAccess>>> cir) {
        if (!RegionWorkers.isWorkerThread()) {
            return;
        }
        ChunkAccess chunk = tessellate$getChunkForWorker(x, z, status, load);
        cir.setReturnValue(chunk == null
            ? GenerationChunkHolder.UNLOADED_CHUNK_FUTURE
            : CompletableFuture.completedFuture(ChunkResult.of(chunk)));
    }

    @Override
    public void tessellate$markUnsaved(int x, int z) {
        ChunkHolder holder = this.getVisibleChunkIfPresent(ChunkPos.asLong(x, z));
        ChunkAccess chunk = holder == null ? null
            : holder.getChunkIfPresentUnchecked(ChunkStatus.FULL);
        if (chunk != null) {
            chunk.setUnsaved(true);
        }
    }

    // Held here rather than in a map keyed by level: the chunk references its level, so a weak
    // map would keep every level alive. Two workers may each build one; either will do.
    @Unique
    @Nullable
    private volatile EmptyLevelChunk tessellate$emptyChunk;

    @Override
    public EmptyLevelChunk tessellate$emptyChunk() {
        EmptyLevelChunk chunk = this.tessellate$emptyChunk;
        if (chunk == null) {
            chunk = new EmptyLevelChunk(this.level, new ChunkPos(0, 0), this.level.registryAccess()
                .registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.PLAINS));
            this.tessellate$emptyChunk = chunk;
        }
        return chunk;
    }

    @Override
    @Nullable
    public ChunkAccess tessellate$getChunkForWorker(int x, int z, ChunkStatus status,
                                                    boolean load) {
        WorkerChunkCache cache = status == ChunkStatus.FULL ? RegionWorkers.chunkCache() : null;
        if (cache == null) {
            return tessellate$findForWorker(x, z, status, load);
        }
        LevelChunk seen = cache.get(this.level, x, z);
        if (seen != null) {
            return seen;
        }
        ChunkAccess found = tessellate$findForWorker(x, z, status, load);
        if (found instanceof LevelChunk chunk) {
            cache.offer(chunk, x, z);
        }
        return found;
    }

    @Unique
    @Nullable
    private ChunkAccess tessellate$findForWorker(int x, int z, ChunkStatus status, boolean load) {
        ChunkHolder holder = this.getVisibleChunkIfPresent(ChunkPos.asLong(x, z));
        if (holder != null) {
            ChunkAccess chunk = holder.getChunkIfPresent(status);
            if (chunk != null) {
                return chunk;
            }
            // A full chunk satisfies every status. Holders that mods manage themselves can
            // complete only the full-chunk future and leave the per-status ones empty.
            chunk = holder.getFullChunkFuture().getNow(ChunkHolder.UNLOADED_LEVEL_CHUNK)
                .orElse(null);
            if (chunk != null) {
                return chunk;
            }
        }

        ChunkAccess resolved = WorkerChunkResolvers.resolve(this.level, x, z, status);
        if (resolved != null) {
            return resolved;
        }

        return load ? tessellate$loadForWorker(x, z, status) : null;
    }

    @Unique
    @Nullable
    private ChunkAccess tessellate$loadForWorker(int x, int z, ChunkStatus status) {
        if (MissingChunks.isEmpty(this.level, x, z)) {
            return tessellate$emptyChunk();
        }
        if (ParallelNaturalSpawner.active()) {
            ParallelNaturalSpawner.degradeToSerial("unloaded_chunk",
                "a natural-spawn worker needed unloaded chunk [" + x + ", " + z
                    + "] at status " + status);
            return null;
        }
        ChunkAccess loaded = MainThreadCalls.loadChunk(this.level, x, z, status);
        if (loaded == null) {
            RegionTracker.reportUnavailableChunk(x, z, status);
        }
        return loaded;
    }
}
