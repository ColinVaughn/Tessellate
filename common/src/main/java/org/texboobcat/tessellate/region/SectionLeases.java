package org.texboobcat.tessellate.region;

import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.guard.RegionThreadContext;

// Leases for entity storage, which a region's worker also uses outside its own cells.
//
// A search reads every section in its box, and even reading writes: a section builds its per-class
// index on the first search for a class. So a main-thread search waits for each running region that
// can reach a cell of the box (see reach). Only the main thread starts regions, so none of them can
// start again during the search.
//
// Regions are far enough apart for what a worker usually does. But an entity can move any distance in
// a tick, such as on a moving structure, and look for others all along the way. What a worker cannot
// do on its own there, the main thread does for it, with the regions in question idle.
public final class SectionLeases {

    // The farthest a vanilla block entity searches from its own cell: a full conduit's 96 blocks and
    // the margin of an entity search.
    static final int WORKER_REACH_BLOCKS = 98;

    // Main thread only.
    private static boolean editing;

    private SectionLeases() {
    }

    /** What a region's worker may do with the entity sections of a cell. */
    enum Access {
        /** Everything. */
        OWN,
        /**
         * Read what is in them, as other workers may be doing. Even a search changes a section, as
         * vanilla and mods keep a list for each kind of entity that was looked for.
         */
        BETWEEN,
        /** Nothing: something else may be changing them. */
        SHARED;

        Access and(Access other) {
            return this.compareTo(other) >= 0 ? this : other;
        }
    }

    // Whether something else than the worker of this region may be changing the entity sections of a
    // cell right now, or reading them in case the worker wants to change them.
    static boolean isShared(Regionizer regions, Region own, long cell, int radius) {
        return access(regions, own, cell, radius) == Access.SHARED;
    }

    // A worker writes one cell beyond its region, and beyond the radius the main thread does not
    // wait for it.
    static Access access(Regionizer regions, Region own, long cell, int radius) {
        if (regions.regionForSection(cell) == own) {
            return Access.OWN;
        }
        int x = RegionSectionPos.x(cell);
        int z = RegionSectionPos.z(cell);
        boolean near = false;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                Region region = regions.regionForSection(RegionSectionPos.pack(x + dx, z + dz));
                if (region != null && region != own) {
                    return Access.SHARED;
                }
                near |= region == own;
            }
        }
        if (near) {
            return Access.OWN;
        }
        for (int ring = 2; ring <= radius; ring++) {
            if (isOnRing(regions, own, x, z, ring)) {
                return Access.BETWEEN;
            }
        }
        return Access.SHARED;
    }

    private static boolean isOnRing(Regionizer regions, Region own, int x, int z, int ring) {
        for (int i = -ring; i <= ring; i++) {
            if (regions.regionForSection(RegionSectionPos.pack(x + i, z - ring)) == own
                || regions.regionForSection(RegionSectionPos.pack(x + i, z + ring)) == own
                || regions.regionForSection(RegionSectionPos.pack(x - ring, z + i)) == own
                || regions.regionForSection(RegionSectionPos.pack(x + ring, z + i)) == own) {
                return true;
            }
        }
        return false;
    }

    /**
     * On a worker, for an edit of the sections in two cells: if it may not do that itself, has the
     * main thread do it. False if it is still to be done.
     */
    public static boolean editOnMainThread(LevelRegionIndex index, long cell, long otherCell,
                                           Runnable edit) {
        Region own = RegionThreadContext.current();
        if (own == null || !isShared(index.regionizer(), own, cell, 1)
            && !isShared(index.regionizer(), own, otherCell, 1)) {
            return false;
        }
        return Boolean.TRUE.equals(MainThreadCalls.ask(() -> {
            leaseWithinReach(index, cell);
            leaseWithinReach(index, otherCell);
            if (!MainThreadCalls.commit()) {
                return false;
            }
            boolean before = editing;
            editing = true;
            try {
                edit.run();
            } finally {
                editing = before;
            }
            return true;
        }));
    }

    /**
     * Whether this is the main thread in {@link #editOnMainThread}. The entity is in the middle of
     * its tick, so what the edit does to the lists of entities has to wait, as for a worker.
     */
    public static boolean isEditingForWorker() {
        return editing && !RegionWorkers.isWorkerThread();
    }

    // How many cells beyond its own a region's worker can touch entity sections in.
    static int reach(int sectionShift) {
        return cellsWithin(WORKER_REACH_BLOCKS, sectionShift);
    }

    static int cellsWithin(int blocks, int sectionShift) {
        int cellBlocks = 16 << sectionShift;
        return (blocks + cellBlocks - 1) / cellBlocks;
    }

    // Regions stay further apart than a worker reaches. Then work on a cell some region owns waits
    // for that region alone, and only work in the gap between regions can wait for several.
    static int mergeRadius(int configured, int sectionShift) {
        return Math.max(configured, reach(sectionShift));
    }

    // For a search. Workers leave at the first check, and with no region running nothing is looked
    // up at all.
    static void lease(LevelRegionIndex index, int minCellX, int maxCellX,
                      int minCellZ, int maxCellZ) {
        if (RegionWorkers.isWorkerThread() || !Config.asyncRegionLoops
            || !RegionWorkers.anyTaskInFlight()) {
            return;
        }
        if (index != null && index.level().getServer().isSameThread()
            && RegionThreadContext.onMainThread()) {
            int reach = reach(index.regionizer().sectionShift());
            leaseCells(index, minCellX - reach, maxCellX + reach,
                minCellZ - reach, maxCellZ + reach);
        }
    }

    // Main thread only, before editing a section in the cell. A worker writes entity storage one
    // cell beyond its region (an entity stepping into the buffer) and its searches read further.
    // Without the lease, a write to an unowned buffer cell raced the adjacent worker, and dropping
    // an empty shard there could orphan the section a worker was about to fill.
    public static void leaseWithinReach(LevelRegionIndex index, long cell) {
        leaseAround(index, cell, reach(index.regionizer().sectionShift()));
    }

    // Main thread only, for a change that no search from further away minds, such as a chunk's
    // status: waits only for regions whose workers write to the cell.
    static void leaseNeighbours(LevelRegionIndex index, long cell) {
        leaseAround(index, cell, 1);
    }

    private static void leaseAround(LevelRegionIndex index, long cell, int radius) {
        if (RegionWorkers.anyTaskInFlight()) {
            int x = RegionSectionPos.x(cell);
            int z = RegionSectionPos.z(cell);
            leaseCells(index, x - radius, x + radius, z - radius, z + radius);
        }
    }

    private static void leaseCells(LevelRegionIndex index, int fromX, int toX, int fromZ, int toZ) {
        if (fewerSectionsThanCells(fromX, toX, fromZ, toZ, index.regionizer().sectionCount())) {
            leaseRegionsWithin(index, fromX, toX, fromZ, toZ);
            return;
        }
        for (int x = fromX; x <= toX; x++) {
            for (int z = fromZ; z <= toZ; z++) {
                index.leaseCell(RegionSectionPos.pack(x, z));
            }
        }
    }

    static boolean fewerSectionsThanCells(int fromX, int toX, int fromZ, int toZ, int sections) {
        return (toX - (long) fromX + 1L) * (toZ - (long) fromZ + 1L) > sections;
    }

    // For a box with more cells than the regions have sections: visits the running regions instead.
    private static void leaseRegionsWithin(LevelRegionIndex index, int fromX, int toX,
                                           int fromZ, int toZ) {
        for (Region region : index.regionizer().regions()) {
            RegionTickState state = index.stateFor(region);
            if (state != null && state.isInFlight()
                && region.hasSectionWithin(fromX, toX, fromZ, toZ)) {
                state.awaitIdle();
            }
        }
    }
}
