package org.texboobcat.tessellate.region;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.texboobcat.tessellate.Config;

/**
 * Main-thread leases for an entity, for code that touches one outside its region: the entity
 * form of {@code TessellateApi.leaseRegion}.
 */
public final class EntityLeases {

    private static final int ATTEMPTS = 4;

    private EntityLeases() {
    }

    /**
     * Main thread only: waits until no region can be ticking {@code entity}. A region keeps
     * ticking an entity that has stepped into the unowned buffer cell beside it until its section
     * change replays, so leasing only the owner of the entity's cell is not enough: wait for every
     * region whose worker can reach the cell. Once the position read after a lease falls in an
     * already-leased cell, the entity cannot move until the current main-thread task returns.
     *
     * @throws IllegalStateException if called from any thread but the server's main thread: a
     *     region leasing itself would wait forever
     */
    public static void lease(ServerLevel level, Entity entity) {
        LevelRegionIndex index = RegionTracker.index(level);
        if (index == null || !Config.asyncRegionLoops) {
            return;
        }
        if (RegionWorkers.isWorkerThread() || !level.getServer().isSameThread()) {
            throw new IllegalStateException("an entity lease is main-thread only");
        }
        int shift = index.regionizer().sectionShift();
        long leased = Long.MIN_VALUE;
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            long cell = RegionSectionPos.fromChunkLong(entity.chunkPosition().toLong(), shift);
            if (cell == leased) {
                return;
            }
            SectionLeases.leaseWithinReach(index, cell);
            leased = cell;
        }
    }
}
