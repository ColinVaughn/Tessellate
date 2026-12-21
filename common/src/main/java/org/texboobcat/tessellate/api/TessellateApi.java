package org.texboobcat.tessellate.api;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.guard.RegionThreadContext;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.MainThreadTypes;
import org.texboobcat.tessellate.region.RegionSectionPos;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.Collection;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Compatibility API for mods running under Tessellate's parallel region ticking.
 *
 * <p>Tessellate splits each level into regions and ticks them on worker threads. In the default
 * asynchronous mode a region can still be ticking while the main thread runs server-tick events,
 * packet handlers and commands. A region scope may touch the world it owns; anything else must be
 * handed to the owner with {@link #executeOnRegion}, to the main thread with
 * {@link #executeOnMainThread}, or, on the main thread, made safe with {@link #leaseRegion}.
 *
 * <p>Unsafe entity and block entity types can also be declared without code, through the
 * {@code tessellate:main_thread} entity_type and block_entity_type tags.
 *
 * <p>See {@code docs/supporting-tessellate.md} for the threading model and recipes.
 */
public final class TessellateApi {

    /**
     * Version of this API. 1: the original calls (Tessellate 1.2.13 and older). 2: id
     * registration, leases, global and entity execution, the future-returning supply calls,
     * ChunkPos/Entity/area ownership checks and the status queries. 3: worker chunk resolvers.
     */
    private static final int API_VERSION = 3;
    private static final int ENTITY_HOPS = 3;
    private static final int ENTITY_LEASE_ATTEMPTS = 4;

    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    private static final StackWalker CALLERS =
        StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    private TessellateApi() {
    }

    /**
     * Returns the API version, so a mod built against a newer Tessellate can check which calls
     * exist at runtime. A method rather than a constant, which javac would inline into callers.
     */
    public static int apiVersion() {
        return API_VERSION;
    }

    /**
     * Makes every entity of {@code type} tick on the server's main thread.
     *
     * <p>Call after registration has completed (Fabric {@code onInitialize}, NeoForge
     * {@code FMLCommonSetupEvent}); on NeoForge a {@code DeferredHolder} cannot be resolved in the
     * mod constructor. {@link #registerMainThreadEntityId(ResourceLocation)} and the
     * {@code tessellate:main_thread} tag have no timing constraint. Repeated registrations are
     * harmless.
     *
     * <p>In asynchronous mode each main-thread tick waits for every region to finish, so register
     * only the types that need it and prefer moving just the unsafe operation.
     */
    public static void registerMainThreadEntity(EntityType<?> type) {
        MainThreadTypes.registerEntity(type, callerName());
    }

    /** Like {@link #registerMainThreadEntity(EntityType)}, by registry id. Safe at any time. */
    public static void registerMainThreadEntityId(ResourceLocation entityTypeId) {
        MainThreadTypes.registerEntityId(entityTypeId, callerName());
    }

    /**
     * Makes every block entity of {@code type} tick on the server's main thread. The same timing
     * rules as {@link #registerMainThreadEntity(EntityType)} apply. This is a compatibility
     * fallback; prefer dispatching only the unsafe operation.
     */
    public static void registerMainThreadBlockEntity(BlockEntityType<?> type) {
        MainThreadTypes.registerBlockEntity(type, callerName());
    }

    /** Like {@link #registerMainThreadBlockEntity(BlockEntityType)}, by registry id. */
    public static void registerMainThreadBlockEntityId(ResourceLocation blockEntityTypeId) {
        MainThreadTypes.registerBlockEntityId(blockEntityTypeId, callerName());
    }

    /**
     * Lets region workers read chunks this mod keeps outside the vanilla chunk map, such as
     * sub-level or ship plot chunks, instead of falling back to serial ticking. Call once during
     * mod initialization; see {@link WorkerChunkResolver} for the threading rules. Since API
     * version 3.
     */
    public static void registerWorkerChunkResolver(WorkerChunkResolver resolver) {
        org.texboobcat.tessellate.region.WorkerChunkResolvers.register(
            Objects.requireNonNull(resolver, "resolver"));
    }

    /**
     * Returns whether {@code type} ticks on the main thread, from any source: this API, the
     * {@code tessellate:main_thread} tag, the server config or Tessellate's compatibility rules.
     */
    public static boolean requiresMainThreadEntityTick(EntityType<?> type) {
        return MainThreadTypes.requiresEntity(type);
    }

    /** The block entity counterpart of {@link #requiresMainThreadEntityTick}. */
    public static boolean requiresMainThreadBlockEntityTick(BlockEntityType<?> type) {
        return MainThreadTypes.requiresBlockEntity(type);
    }

    /** @deprecated Internal; always answer per type with {@link #requiresMainThreadBlockEntityTick}. */
    @Deprecated(forRemoval = true)
    public static boolean hasMainThreadBlockEntityTypes() {
        return MainThreadTypes.anyBlockEntityTypes();
    }

    /**
     * Returns whether Tessellate is ticking regions in parallel right now. False when disabled in
     * config or after a fallback to serial ticking, which normally lasts the rest of the session.
     * Can change at runtime, so query it each time rather than caching it.
     */
    public static boolean isParallelTickingActive() {
        return Config.regionsEnabled && Config.parallelTicking && RegionTracker.parallelAllowed()
            && RegionWorkers.isRunning();
    }

    public static boolean isWorkerThread() {
        return RegionWorkers.isWorkerThread();
    }

    /**
     * Returns whether the current call runs inside a region ownership scope. That is usually a
     * worker, but the main thread also enters scopes when it drains a region's work serially. Use
     * {@code server.isSameThread()} to test for the main thread itself.
     */
    public static boolean isRegionThread() {
        return RegionThreadContext.currentBinding() != null;
    }

    /**
     * Returns whether the current call may touch {@code pos} directly: the current region scope
     * owns it, or Tessellate is not managing {@code level} and this is the server thread.
     *
     * <p>Outside a region scope the main thread gets {@code false} while Tessellate manages the
     * level, because in asynchronous mode the owning region may be ticking. Use
     * {@link #leaseRegion} there instead.
     */
    public static boolean ownsCurrentRegion(ServerLevel level, BlockPos pos) {
        Objects.requireNonNull(pos, "pos");
        return ownsChunk(level, pos.getX() >> 4, pos.getZ() >> 4);
    }

    /** Chunk form of {@link #ownsCurrentRegion(ServerLevel, BlockPos)}. */
    public static boolean ownsCurrentRegion(ServerLevel level, ChunkPos chunk) {
        Objects.requireNonNull(chunk, "chunk");
        return ownsChunk(level, chunk.x, chunk.z);
    }

    /**
     * Returns whether the current call may touch {@code entity}, judged by the chunk it stands in.
     * Always {@code false} for an entity outside a server level.
     */
    public static boolean ownsCurrentRegion(Entity entity) {
        Objects.requireNonNull(entity, "entity");
        return entity.level() instanceof ServerLevel level
            && ownsCurrentRegion(level, entity.blockPosition());
    }

    /**
     * Returns whether the current call owns every chunk within {@code radiusBlocks} of
     * {@code center}: the guard for multiblocks, area effects and scans. Ownership does not imply
     * the chunks are loaded; read them with {@code getChunkSource().getChunkNow} on a worker.
     */
    public static boolean ownsCurrentRegion(ServerLevel level, BlockPos center, int radiusBlocks) {
        Objects.requireNonNull(center, "center");
        requireRadius(radiusBlocks);
        for (int x = (center.getX() - radiusBlocks) >> 4; x <= (center.getX() + radiusBlocks) >> 4; x++) {
            for (int z = (center.getZ() - radiusBlocks) >> 4; z <= (center.getZ() + radiusBlocks) >> 4; z++) {
                if (!ownsChunk(level, x, z)) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Fails unless the current call may touch {@code pos}. On the main thread, outside any region
     * scope, it first waits for the owning region to finish its tick, as a vanilla
     * {@code setBlock} there does, and then passes.
     */
    public static void requireCurrentRegion(ServerLevel level, BlockPos pos) {
        if (ownsCurrentRegion(level, pos)) {
            return;
        }
        if (!isRegionThread() && level.getServer().isSameThread()) {
            leaseRegion(level, pos, 0);
            return;
        }
        throw new IllegalStateException("current region does not own " + pos + " in "
            + level.dimension().location());
    }

    /**
     * Main thread only: waits until no region is ticking any chunk within {@code radiusBlocks}
     * of {@code pos}, so the caller may read and write there. Server-tick events, packet handlers
     * and other main-thread code need this before touching entities or block entities directly;
     * Tessellate already does it for {@code setBlock} and {@code getBlockEntity}.
     *
     * <p>The lease lasts until the current main-thread task returns; do not keep or cache it.
     * It may block briefly on a region that is mid-tick.
     *
     * @throws IllegalStateException if called from any thread but the server's main thread
     */
    public static void leaseRegion(ServerLevel level, BlockPos pos, int radiusBlocks) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(pos, "pos");
        requireRadius(radiusBlocks);
        if (RegionWorkers.isWorkerThread() || !level.getServer().isSameThread()) {
            throw new IllegalStateException("leaseRegion is main-thread only; from a region use "
                + "executeOnRegion or executeOnMainThread");
        }
        LevelRegionIndex index = RegionTracker.index(level);
        if (index == null || !Config.asyncRegionLoops) {
            return;
        }
        for (int x = (pos.getX() - radiusBlocks) >> 4; x <= (pos.getX() + radiusBlocks) >> 4; x++) {
            for (int z = (pos.getZ() - radiusBlocks) >> 4; z <= (pos.getZ() + radiusBlocks) >> 4; z++) {
                index.leaseChunk(ChunkPos.asLong(x, z));
            }
        }
    }

    /**
     * Runs {@code work} in the region that owns {@code pos}.
     *
     * <ul>
     *   <li>If the current call already owns {@code pos}, {@code work} runs inline, before this
     *       method returns.</li>
     *   <li>Otherwise it is queued and runs when the owner next ticks. There is no latency bound:
     *       a region still finishing its last tick, or held back while nearby chunks load, is
     *       skipped, so work can wait several ticks.</li>
     *   <li>A position no region owns (not entity-ticking, or unloaded) runs on the main thread.
     *       Do not rely on the chunk being loaded there.</li>
     *   <li>Work queued for one region runs in submission order. There is no ordering between
     *       different regions.</li>
     *   <li>Inline work throws to the caller, as a direct call would. An exception from queued
     *       work is logged.</li>
     * </ul>
     */
    public static void executeOnRegion(ServerLevel level, BlockPos pos, Runnable work) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(pos, "pos");
        Objects.requireNonNull(work, "work");
        if (ownsCurrentRegion(level, pos)) {
            work.run();
            return;
        }
        LevelRegionIndex index = RegionTracker.index(level);
        if (index == null) {
            executeOnMainThread(work);
        } else if (!drainsRegionWork(index)) {
            executeOnMainThread(level, pos.immutable(), work);
        } else {
            index.enqueueRegionWork(pos.immutable(), work);
        }
    }

    // Only the scoped entity, scheduled-tick and block-event passes drain queued region work. With
    // all three switched off nothing would ever run it.
    private static boolean drainsRegionWork(LevelRegionIndex index) {
        return Config.scopedEntityTicking || Config.scopedScheduledTicks
            || index.blockEvents().regionalRouting();
    }

    /**
     * Queues {@code work} for the server's main thread and returns before it runs, even when
     * called from the main thread. It runs once the calling region has finished its tick. It does
     * not wait for other regions: touch region-owned state there through {@link #leaseRegion} or
     * use {@link #executeOnMainThread(ServerLevel, BlockPos, Runnable)}. Exceptions are logged.
     */
    public static void executeOnMainThread(Runnable work) {
        Objects.requireNonNull(work, "work");
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.MOD_COMPATIBILITY, logged(work,
            "executeOnMainThread"));
    }

    /**
     * Queues main-thread work that touches {@code target}: before it runs, the region owning
     * {@code target} is leased as by {@link #leaseRegion}.
     */
    public static void executeOnMainThread(ServerLevel level, BlockPos target, Runnable work) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(work, "work");
        BlockPos pos = target.immutable();
        executeOnMainThread(() -> {
            leaseRegion(level, pos, 0);
            work.run();
        });
    }

    /**
     * Queues {@code work} for the main thread once every region in every level is idle. For rare
     * world-wide changes (iterating all entities, rebuilding a global structure); it pauses all
     * parallel ticking until it has run, so do not use it per tick.
     */
    public static void executeGlobally(Runnable work) {
        Objects.requireNonNull(work, "work");
        DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.MOD_COMPATIBILITY,
            logged(work, "executeGlobally"));
    }

    /**
     * Runs {@code work} with {@code entity} in whichever scope may touch it: inline if the current
     * call owns the entity, otherwise in the region that owns it when the work runs. If the entity
     * moves to another region before then, the work follows it; after a few moves it runs on the
     * main thread with the entity's area leased. A removed entity (killed, unloaded, or replaced
     * by a copy on a non-player dimension change) is skipped: {@code work} does not run.
     *
     * <p>Exceptions are handled as for {@link #executeOnRegion}: thrown when inline, else logged.
     *
     * @throws IllegalArgumentException if the entity is not in a server level
     */
    public static <E extends Entity> void executeOnEntity(E entity, Consumer<? super E> work) {
        Objects.requireNonNull(entity, "entity");
        Objects.requireNonNull(work, "work");
        dispatchToEntity(serverLevel(entity), entity, work, ENTITY_HOPS);
    }

    /**
     * {@link #executeOnRegion} returning a future completed with {@code work}'s result, or
     * exceptionally with what it threw.
     *
     * <p>Never block on the future ({@code join}, {@code get}) from the main thread or a region:
     * the work may need that thread to run, and the wait would deadlock. Dependent actions
     * ({@code thenAccept}, ...) run on the thread that completes it, which is the target region,
     * not the caller's; to continue in your own region, hand back with {@link #executeOnRegion}.
     * The future never completes if the server stops before the work runs.
     */
    public static <T> CompletableFuture<T> supplyOnRegion(ServerLevel level, BlockPos pos, Supplier<T> work) {
        Objects.requireNonNull(work, "work");
        CompletableFuture<T> result = new CompletableFuture<>();
        executeOnRegion(level, pos, () -> complete(result, work));
        return result;
    }

    /**
     * {@link #executeOnMainThread(Runnable)} returning a future. The same rules as
     * {@link #supplyOnRegion} apply: do not block on it from the main thread or a region.
     */
    public static <T> CompletableFuture<T> supplyOnMainThread(Supplier<T> work) {
        Objects.requireNonNull(work, "work");
        CompletableFuture<T> result = new CompletableFuture<>();
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.MOD_COMPATIBILITY,
            () -> complete(result, work));
        return result;
    }

    /**
     * {@link #executeOnMainThread(ServerLevel, BlockPos, Runnable)} returning a future. The same
     * rules as {@link #supplyOnRegion} apply.
     */
    public static <T> CompletableFuture<T> supplyOnMainThread(ServerLevel level, BlockPos target,
                                                            Supplier<T> work) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(work, "work");
        BlockPos pos = Objects.requireNonNull(target, "target").immutable();
        return supplyOnMainThread(() -> {
            leaseRegion(level, pos, 0);
            return work.get();
        });
    }

    // Bounded so an entity crossing region borders cannot bounce the work around forever.
    private static <E extends Entity> void dispatchToEntity(ServerLevel level, E entity,
                                                            Consumer<? super E> work,
                                                            int hops) {
        executeOnRegion(level, entity.blockPosition(), () -> {
            if (entity.isRemoved()) {
                return;
            }
            ServerLevel current = serverLevel(entity);
            if (!isRegionThread()) {
                leaseEntity(current, entity);
                work.accept(entity);
            } else if (ownsCurrentRegion(entity)) {
                work.accept(entity);
            } else if (hops > 0) {
                dispatchToEntity(current, entity, work, hops - 1);
            } else {
                executeOnMainThread(() -> {
                    if (!entity.isRemoved()) {
                        leaseEntity(serverLevel(entity), entity);
                        work.accept(entity);
                    }
                });
            }
        });
    }

    // A region keeps ticking an entity that has stepped into the unowned buffer cell beside it
    // until its section change replays, so leasing only the owner of the entity's cell is not
    // enough: wait for the owners of the neighbouring cells too. Once the position read after a
    // lease falls in an already-leased cell, the entity cannot move until this task returns.
    private static void leaseEntity(ServerLevel level, Entity entity) {
        LevelRegionIndex index = RegionTracker.index(level);
        if (index == null || !Config.asyncRegionLoops) {
            return;
        }
        int shift = index.regionizer().sectionShift();
        long leased = Long.MIN_VALUE;
        for (int attempt = 0; attempt < ENTITY_LEASE_ATTEMPTS; attempt++) {
            long cell = RegionSectionPos.fromChunkLong(entity.chunkPosition().toLong(), shift);
            if (cell == leased) {
                return;
            }
            index.leaseCellAndNeighbours(cell);
            leased = cell;
        }
    }

    private static ServerLevel serverLevel(Entity entity) {
        if (entity.level() instanceof ServerLevel level) {
            return level;
        }
        throw new IllegalArgumentException("entity is not in a server level: " + entity);
    }

    private static <T> void complete(CompletableFuture<T> result, Supplier<T> work) {
        try {
            result.complete(work.get());
        } catch (Throwable failure) {
            result.completeExceptionally(failure);
        }
    }

    static void configureMainThreadEntities(Collection<String> entityIds) {
        MainThreadTypes.configureEntities(entityIds);
    }

    static void configureRemoteMainThreadEntities(Collection<String> entityIds) {
        MainThreadTypes.configureRemoteEntities(entityIds);
    }

    static void configureMainThreadBlockEntities(Collection<String> blockEntityIds) {
        MainThreadTypes.configureBlockEntities(blockEntityIds);
    }

    static void configureRemoteMainThreadBlockEntities(Collection<String> blockEntityIds) {
        MainThreadTypes.configureRemoteBlockEntities(blockEntityIds);
    }

    // Without an index Tessellate is not managing the level, so the server thread may do anything,
    // as in vanilla. With one, the main thread is excluded: an async region may be mid-tick.
    private static boolean ownsChunk(ServerLevel level, int chunkX, int chunkZ) {
        Objects.requireNonNull(level, "level");
        RegionThreadContext.Binding binding = RegionThreadContext.currentBinding();
        LevelRegionIndex index = RegionTracker.index(level);
        if (binding == null) {
            return index == null && level.getServer().isSameThread();
        }
        return index != null && binding.levelKey().equals(index.levelKey())
            && binding.region().ownsChunk(chunkX, chunkZ);
    }

    private static void requireRadius(int radiusBlocks) {
        if (radiusBlocks < 0) {
            throw new IllegalArgumentException("radiusBlocks must not be negative: " + radiusBlocks);
        }
    }

    private static Runnable logged(Runnable work, String via) {
        return () -> {
            try {
                work.run();
            } catch (Exception failure) {
                LOGGER.error("tessellate: a task queued through TessellateApi.{} failed", via, failure);
            }
        };
    }

    private static String callerName() {
        return CALLERS.walk(frames -> frames.map(StackWalker.StackFrame::getDeclaringClass)
            .filter(type -> type != TessellateApi.class)
            .findFirst()
            .map(Class::getName)
            .orElse("unknown"));
    }
}
