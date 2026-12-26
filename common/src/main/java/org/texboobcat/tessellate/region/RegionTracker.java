package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.CompatibilityReporter;
import org.slf4j.Logger;
import org.texboobcat.tessellate.guard.ViolationLog;

import javax.annotation.Nullable;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// Server-wide registry of per-level region indexes, plus the shared violation log.
public final class RegionTracker {

    private static final Logger LOGGER = LogUtils.getLogger();

    private static final Map<ResourceKey<Level>, LevelRegionIndex> INDEXES = new ConcurrentHashMap<>();
    private static final ViolationLog VIOLATIONS = new ViolationLog();

    private RegionTracker() {
    }

    private static volatile long serverTickNanos;

    // The server's own smoothed tick time.
    public static long serverTickNanos() {
        return serverTickNanos;
    }

    public static void recordServerTickNanos(long nanos) {
        serverTickNanos = nanos;
    }

    private static boolean betweenTicks;

    // The time regions get this tick depends on these; see TickClock.
    public static void beginServerTick(long nanosPerTick, boolean wholeTick) {
        betweenTicks = false;
        RegionGate.CLOCK.beginTick(System.nanoTime(),
            wholeTick ? TickClock.WHOLE_TICK : nanosPerTick);
    }

    public static void endServerTick() {
        RegionGate.CLOCK.endTick(System.nanoTime());
        betweenTicks = true;
        startLateTurns();
    }

    public static long currentTick() {
        return RegionGate.CLOCK.tick();
    }

    public static void startLateTurns() {
        if (!betweenTicks) {
            return;
        }
        for (LevelRegionIndex index : INDEXES.values()) {
            index.startLateTurns();
        }
    }

    public static ViolationLog violations() {
        return VIOLATIONS;
    }

    public static void onLevelLoad(ServerLevel level) {
        if (!Config.regionsEnabled) {
            return;
        }
        LevelRegionIndex index = new LevelRegionIndex(level);
        INDEXES.put(level.dimension(), index);

        // The sharded storage is built inside the entity manager's constructor, which knows
        // nothing about its level. Binding it here is what lets a storage write ask whether the
        // region owning that cell is currently ticking.
        RegionShardedEntityStorage<?> sharded =
            EntityStorageBinding.shardedStorageOf(level);
        if (sharded != null) {
            sharded.bindIndex(index);
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        LevelRegionIndex index = INDEXES.get(level.dimension());
        if (index != null) {
            MainThreadBoundaries.measure(MainThreadBoundaries.Boundary.TOPOLOGY_BARRIER,
                MainThreadBoundaries.globalSource(index.levelKey()),
                RegionTracker::quiesceAndDrain);
            // Work queued through TessellateApi.executeOnRegion would otherwise vanish with the
            // index. Each runs under its region's scope, as it would have on the next tick.
            index.runPerRegionThenUnbound(() -> { });
        }
        INDEXES.remove(level.dimension());
    }

    // A chunk crossed the entity-ticking threshold. Main thread, from ChunkMapMixin.
    //
    // This fires during level load too, before onLevelLoad has created the index, so
    // a missing index is normal rather than an error. The periodic verify rescan reconciles
    // anything that arrived in that window.
    public static void onChunkStatusChange(ServerLevel level, long chunkPos, boolean entityTicking) {
        if (!Config.regionsEnabled) {
            return;
        }
        LevelRegionIndex index = INDEXES.get(level.dimension());
        if (index != null) {
            index.onChunkStatusChange(chunkPos, entityTicking);
        }
    }

    // The previous tick alone, matching the regions' own last-tick costs the throttle compares it
    // with. The server's hundred-tick average lags: after the throttle cuts region work, the stale
    // average reads as overhead and over-throttles for seconds. tickServer stores slot
    // tickCount % 100 after the level ticks, so the slot before the current count is complete.
    private static long lastServerTickNanos(@Nullable net.minecraft.server.MinecraftServer server) {
        if (server == null || server.getTickCount() <= 1) {
            return 0L;
        }
        long[] times = server.getTickTimesNanos();
        return times[(server.getTickCount() - 1) % times.length];
    }

    public static void onLevelTick(ServerLevel level) {
        if (!Config.regionsEnabled) {
            return;
        }
        LevelRegionIndex index = INDEXES.get(level.dimension());
        if (index != null) {
            MainThreadCalls.serve();
            recordServerTickNanos(lastServerTickNanos(level.getServer()));
            index.tick();
            reconcileScheduledTicks(level, index);
        }
    }

    static void updateLinks(ServerLevel level) {
        LevelRegionIndex index = Config.regionsEnabled ? index(level) : null;
        if (index != null && index.updateLinks()) {
            reconcileScheduledTicks(level, index);
        }
    }

    private static void reconcileScheduledTicks(ServerLevel level, LevelRegionIndex index) {
        if (level.getBlockTicks() instanceof RegionalLevelTicks<?> blockTicks) {
            blockTicks.reconcile(index);
        }
        if (level.getFluidTicks() instanceof RegionalLevelTicks<?> fluidTicks) {
            fluidTicks.reconcile(index);
        }
    }

    @Nullable
    public static LevelRegionIndex index(ServerLevel level) {
        return INDEXES.get(level.dimension());
    }

    public static Collection<LevelRegionIndex> indexes() {
        return INDEXES.values();
    }

    // Commands, saves and shutdown all need the same consistent-world boundary.
    public static void quiesceAndDrain() {
        // Keeps the regions idle until the next server tick.
        betweenTicks = false;
        if (RegionWorkers.anyTaskInFlight()) {
            RegionWorkers.awaitIdle();
        }
        for (LevelRegionIndex index : java.util.List.copyOf(INDEXES.values())) {
            index.awaitAllRegions();
            index.drainDeferredCallbacks();
        }
        DeferredMainThreadWork.drain();
    }

    // Used by deferred handoffs to avoid replaying into a region that still owns its tick.
    public static boolean regionIdle(String levelKey, int regionId) {
        for (LevelRegionIndex index : INDEXES.values()) {
            if (index.levelKey().equals(levelKey)) {
                return index.regionIdle(regionId);
            }
        }
        return true;
    }

    // Whether parallel region ticking is still permitted this session.
    //
    // Set false permanently by degradeToSerial. Volatile because worker threads set it
    // and the main thread reads it at the start of every tick.
    private static volatile boolean parallelAllowed = true;
    private static volatile String degradeReason;
    // Set by forceSerial (config or remote rules): a fallback reset must not undo that decision.
    private static volatile boolean forcedSerial;
    private static final java.util.concurrent.atomic.AtomicLong UNAVAILABLE_CHUNKS =
        new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong DEFERRED_AUTOSAVES =
        new java.util.concurrent.atomic.AtomicLong();

    public static boolean parallelAllowed() {
        return parallelAllowed;
    }

    @Nullable
    public static String degradeReason() {
        return degradeReason;
    }

    public static long unavailableChunks() {
        return UNAVAILABLE_CHUNKS.get();
    }

    public static void recordDeferredAutosave() {
        DEFERRED_AUTOSAVES.incrementAndGet();
    }

    public static long deferredAutosaves() {
        return DEFERRED_AUTOSAVES.get();
    }

    // Permanently stops parallel ticking for this session.
    //
    // Deliberately one-way. A condition that made concurrent ticking unsafe once will recur,
    // and flapping between modes would make the failure far harder to diagnose than simply
    // running single-threaded for the rest of the session.
    public static void degradeToSerial(String reason) {
        degradeToSerial("unknown_safety_check", reason, null);
    }

    public static void degradeToSerial(String reason, @Nullable Throwable failure) {
        degradeToSerial(failure == null ? "unknown_safety_check" : "worker_exception",
            reason, failure);
    }

    public static void degradeToSerial(String reasonCode, String reason) {
        degradeToSerial(reasonCode, reason, null);
    }

    private static void degradeToSerial(String reasonCode, String reason,
                                        @Nullable Throwable failure) {
        if (claimSerial(reason)) {
            // Check-based fallbacks carry no exception; in dev mode log the call site anyway, and
            // hand it to the reporter so it can name the suspect mod.
            Throwable site = failure;
            if (site == null && Config.devMode) {
                site = new Throwable("tessellate dev mode: call site of " + reasonCode);
                LOGGER.warn("tessellate: dev mode stack for the serial fallback below", site);
            }
            CompatibilityReporter.report("region-ticking", "serial-fallback",
                "falling back to serial region ticking for this session: " + reason, site,
                reasonCode);
        }
    }

    public static void forceSerial(String reason) {
        if (claimSerial(reason)) {
            forcedSerial = true;
            LOGGER.warn("tessellate: using serial region ticking: {}", reason);
        }
    }

    // Dev mode: lets a mod developer retry after a fallback without restarting. Runs from a
    // command, so every region is idle.
    public static synchronized boolean resetDegradedSerial() {
        if (parallelAllowed || forcedSerial) {
            return false;
        }
        parallelAllowed = true;
        degradeReason = null;
        return true;
    }

    // Workers can fail at the same moment; only the first may record the reason and report it.
    private static synchronized boolean claimSerial(String reason) {
        if (!parallelAllowed) {
            return false;
        }
        parallelAllowed = false;
        degradeReason = reason;
        return true;
    }

    // A worker asked for a chunk that was not already loaded.
    //
    // Usually the main thread loads it meanwhile; see MainThreadCalls. Where the worker cannot wait
    // for that, the only safe response is to stop ticking in parallel.
    public static void reportUnavailableChunk(int chunkX, int chunkZ, Object status) {
        UNAVAILABLE_CHUNKS.incrementAndGet();
        degradeToSerial("unloaded_chunk", "a region worker needed chunk [" + chunkX + ", "
            + chunkZ + "] at status " + status + ", which was not loaded. Fetching it would "
            + "have required the main thread.");
    }

    public static void reset() {
        INDEXES.clear();
        VIOLATIONS.clear();
        parallelAllowed = true;
        degradeReason = null;
        forcedSerial = false;
        UNAVAILABLE_CHUNKS.set(0);
        DEFERRED_AUTOSAVES.set(0);
        serverTickNanos = 0L;
        DeferredMainThreadWork.reset();
        PhaseStats.reset();
        MainThreadBoundaries.reset();
        ParallelNaturalSpawner.reset();
    }
}
