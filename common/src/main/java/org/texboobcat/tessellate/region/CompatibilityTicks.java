package org.texboobcat.tessellate.region;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.api.TessellateApi;

import javax.annotation.Nullable;
import java.util.function.Consumer;

/** Internal routing for whole-tick compatibility fallbacks. */
public final class CompatibilityTicks {

    private static final TickLock ENTITY_TICK_LOCK = new TickLock();
    private static volatile boolean remoteEntitySerialization;

    private CompatibilityTicks() {
    }

    // Runs for every entity on every tick, so the common path builds no lambdas.
    public static void tickEntity(Entity entity, Consumer<Entity> consumer) {
        if (RegionWorkers.isWorkerThread()
            && TessellateApi.requiresMainThreadEntityTick(entity.getType())) {
            RegionTurn.deferTick(entity, () -> serializedEntityTick(entity, consumer));
            return;
        }
        serializedEntityTick(entity, consumer);
    }

    /** Whether a worker may wait for the entity tick of another region. */
    public static boolean serializesEntityTicks() {
        return Config.serializeEntityTicks || remoteEntitySerialization;
    }

    private static void serializedEntityTick(Entity entity, Consumer<Entity> consumer) {
        if (!serializesEntityTicks()) {
            acceptEntityTick(entity, consumer);
            return;
        }
        awaitRegionsBeforeLocking();
        ENTITY_TICK_LOCK.run(() -> acceptEntityTick(entity, consumer));
    }

    // The main thread can wait for a region while it ticks an entity, and that region's worker may
    // want the lock. Only the main thread starts regions, so once none runs none will until it is
    // done.
    private static void awaitRegionsBeforeLocking() {
        if (!RegionWorkers.isWorkerThread()) {
            RegionWorkers.awaitAsyncTasks();
        }
    }

    private static void acceptEntityTick(Entity entity, Consumer<Entity> consumer) {
        boolean worker = RegionWorkers.isWorkerThread();
        Entity outer = worker ? MissingChunks.ticking(entity) : null;
        try {
            consumer.accept(entity);
        } catch (RuntimeException | Error failure) {
            if (worker) {
                String entityTypeId = BuiltInRegistries.ENTITY_TYPE.getKey(
                    entity.getType()).toString();
                throw entityTickFailure(entityTypeId, failure);
            }
            throw failure;
        } finally {
            if (worker) {
                MissingChunks.ticking(outer);
            }
        }
    }

    static RuntimeException entityTickFailure(String entityTypeId, Throwable failure) {
        return new TickFailure(entityTypeId, null, failure);
    }

    static RuntimeException blockEntityTickFailure(String blockEntityTypeId, Throwable failure) {
        return new TickFailure(null, blockEntityTypeId, failure);
    }

    @Nullable
    public static String failedEntityTypeId(@Nullable Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof TickFailure tickFailure) {
                return tickFailure.entityTypeId;
            }
        }
        return null;
    }

    @Nullable
    public static String failedBlockEntityTypeId(@Nullable Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof TickFailure tickFailure) {
                return tickFailure.blockEntityTypeId;
            }
        }
        return null;
    }

    public static void configureRemoteEntitySerialization(boolean enabled) {
        remoteEntitySerialization = enabled;
    }

    static void runEntityTick(Runnable tick) {
        if (!serializesEntityTicks()) {
            tick.run();
            return;
        }
        awaitRegionsBeforeLocking();
        // A single lock is intentionally global because compatibility state may be shared by
        // unrelated entity types and regions.
        ENTITY_TICK_LOCK.run(tick);
    }

    static boolean deferEntity(EntityType<?> type, Runnable tick) {
        if (!RegionWorkers.isWorkerThread()
            || !TessellateApi.requiresMainThreadEntityTick(type)) {
            return false;
        }
        DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.MOD_COMPATIBILITY, tick);
        return true;
    }

    public static boolean deferBlockEntity(BlockEntity blockEntity, Runnable tick) {
        if (!RegionWorkers.isWorkerThread()
            || !TessellateApi.requiresMainThreadBlockEntityTick(blockEntity.getType())) {
            return false;
        }
        RegionTurn.deferTick(blockEntity, tick);
        return true;
    }

    // Resolved only once a tick has failed, keeping the lookup off the per-tick path.
    public static RuntimeException blockEntityTickFailure(@Nullable BlockEntity blockEntity,
                                                          TickingBlockEntity ticker,
                                                          Throwable failure) {
        String blockEntityTypeId = blockEntity == null ? ticker.getType()
            : String.valueOf(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(blockEntity.getType()));
        return blockEntityTickFailure(blockEntityTypeId, failure);
    }

    private static final class TickFailure extends RuntimeException {

        @Nullable private final String entityTypeId;
        @Nullable private final String blockEntityTypeId;

        private TickFailure(@Nullable String entityTypeId, @Nullable String blockEntityTypeId,
                            Throwable cause) {
            super("tick failed for " + (entityTypeId == null ? blockEntityTypeId : entityTypeId),
                cause);
            this.entityTypeId = entityTypeId;
            this.blockEntityTypeId = blockEntityTypeId;
        }
    }
}
