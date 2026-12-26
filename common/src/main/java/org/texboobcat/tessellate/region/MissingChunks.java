package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.util.function.Supplier;

/**
 * When a region worker may take a chunk that is not loaded to be empty. Vanilla loads the chunk,
 * which a worker cannot do, so otherwise the server falls back to serial ticking.
 *
 * The chunks around everything that ticks are loaded. So this is only about an entity that has left
 * them during its own tick, and about blocks that a mob remembers from before it was carried or
 * teleported away.
 */
public final class MissingChunks {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ThreadLocal<MissingChunks> OWN =
        ThreadLocal.withInitial(MissingChunks::new);

    @Nullable
    private Entity ticking;
    // The entity whose tick that tick is part of: the vehicle of a passenger.
    @Nullable
    private Entity outer;
    private boolean remembering;
    // Whether a chunk was missing since this was last reset.
    private boolean missed;

    private MissingChunks() {
    }

    /**
     * Makes a check of a block that a mob remembers, such as its bed or the next step of its path,
     * which may be anywhere. On a worker, the block is air if its chunk is not loaded.
     */
    public static <T> T remembering(Supplier<T> check) {
        MissingChunks own = RegionWorkers.isWorkerThread() ? OWN.get() : null;
        if (own == null || own.remembering) {
            return check.get();
        }
        own.remembering = true;
        try {
            return check.get();
        } finally {
            own.remembering = false;
        }
    }

    /**
     * As {@link #remembering}, for a look at the blocks on the way that an entity is about to move,
     * which may be longer than its own speed says.
     */
    public static <T> T alongTheWay(Supplier<T> look) {
        return remembering(look);
    }

    /**
     * As {@link #alongTheWay}, for the look for water and the like that breaks the fall of an
     * entity. Loading all chunks on the way of an entity that was carried far would take minutes.
     * Where one is missing, the fall counts as broken: it must not kill what water would have saved.
     */
    public static BlockHitResult breaksFall(Supplier<BlockHitResult> look) {
        if (!RegionWorkers.isWorkerThread()) {
            return look.get();
        }
        MissingChunks own = OWN.get();
        own.missed = false;
        BlockHitResult hit = alongTheWay(look);
        return own.missed && hit.getType() == HitResult.Type.MISS
            ? new BlockHitResult(hit.getLocation(), hit.getDirection(), hit.getBlockPos(), false)
            : hit;
    }

    /** Sets the entity that this worker ticks from here on, or null. Returns the one before. */
    @Nullable
    static Entity ticking(@Nullable Entity entity) {
        MissingChunks own = OWN.get();
        Entity before = own.ticking;
        own.ticking = entity;
        return before;
    }

    /** Runs the tick of an entity that ticks within the tick of another, as a passenger does. */
    public static void whileTicking(Entity entity, Runnable tick) {
        if (!RegionWorkers.isWorkerThread()) {
            tick.run();
            return;
        }
        MissingChunks own = OWN.get();
        Entity vehicle = own.ticking;
        Entity outer = own.outer;
        own.ticking = entity;
        own.outer = vehicle;
        try {
            tick.run();
        } finally {
            own.ticking = vehicle;
            own.outer = outer;
        }
    }

    /** The entity that this worker ticks, or null if it ticks none. */
    @Nullable
    public static Entity ticking() {
        return OWN.get().ticking;
    }

    /** Worker thread: whether the chunk, which is not loaded, is to be taken as empty. */
    public static boolean isEmpty(Level level, int chunkX, int chunkZ) {
        MissingChunks own = OWN.get();
        own.missed = true;
        // A passenger that dismounts looks for a place beside its vehicle.
        return own.remembering || isOnTheWay(own.ticking, level, chunkX, chunkZ)
            || isOnTheWay(own.outer, level, chunkX, chunkZ);
    }

    private static boolean isOnTheWay(@Nullable Entity entity, Level level, int chunkX,
                                      int chunkZ) {
        if (entity == null || entity.level() != level
            || !isOnTheWay(chunkX, entity.xo, entity.getX(), entity.getDeltaMovement().x)
            || !isOnTheWay(chunkZ, entity.zo, entity.getZ(), entity.getDeltaMovement().z)) {
            return false;
        }
        if (isOnTheWay(chunkX, entity.xo, entity.xo, 0.0)
            && isOnTheWay(chunkZ, entity.zo, entity.zo, 0.0)) {
            LOGGER.debug("tessellate: chunk [{}, {}] beside ticking {} is not loaded", chunkX,
                chunkZ, entity);
        }
        return true;
    }

    // Between where the entity was before this tick and where it is or would be next, and a chunk
    // to either side.
    static boolean isOnTheWay(int chunk, double before, double now, double movement) {
        double first = Math.min(before, Math.min(now, now + movement));
        double last = Math.max(before, Math.max(now, now + movement));
        return chunk >= Math.floor(first / 16.0) - 1.0 && chunk <= Math.floor(last / 16.0) + 1.0;
    }
}
