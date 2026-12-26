package org.texboobcat.tessellate.guard;

import org.texboobcat.tessellate.region.Region;
import org.texboobcat.tessellate.region.RegionSectionPos;

// A region may touch the chunks it owns and read any other chunk of its own level, because the
// buffer between regions is read-shared. The main thread may touch anything.
public final class Ownership {

    public enum Mode {
        READ,
        WRITE
    }

    private Ownership() {
    }

    // Returns true if the access is permitted. In degrade mode a violation returns false but does
    // not throw, because aborting mid-operation would leave partially applied state.
    public static boolean check(String levelKey, long chunkPos, Mode mode, ViolationLog log, boolean strict) {
        RegionThreadContext.Binding binding = RegionThreadContext.currentBinding();
        if (binding == null) {
            return true;
        }

        Region region = binding.region();
        boolean sameLevel = binding.levelKey().equals(levelKey);
        if (sameLevel && region.ownsChunkLong(chunkPos)) {
            return true;
        }
        if (sameLevel && mode == Mode.READ) {
            return true;
        }

        int chunkX = (int) chunkPos;
        int chunkZ = (int) (chunkPos >> 32);
        String site = callSite();

        String message = "region#" + region.id() + " (" + binding.levelKey() + ") performed a "
            + mode + " on " + levelKey + " chunk [" + chunkX + ", " + chunkZ
            + "] it does not own, at " + site;

        if (strict) {
            throw new RegionViolationException(message);
        }
        log.record(region.id(), levelKey, chunkX, chunkZ, mode, site);
        return false;
    }

    // A worker may write one cell beyond its region: an entity it ticks can step across the cell
    // boundary. Two regions cannot reach the same cell, because the merge radius keeps them at
    // least three cells apart. Reads are not checked; the read path is too hot.
    public static boolean checkRegionCell(long cell, ViolationLog log, boolean strict) {
        RegionThreadContext.Binding binding = RegionThreadContext.currentBinding();
        if (binding == null) {
            return true;
        }

        Region region = binding.region();
        if (region.ownsSection(cell) || ownsNeighbourOf(region, cell)) {
            return true;
        }

        int cellX = RegionSectionPos.x(cell);
        int cellZ = RegionSectionPos.z(cell);
        String site = callSite();
        String message = "region#" + region.id() + " (" + binding.levelKey()
            + ") wrote entity storage for cell " + RegionSectionPos.toString(cell)
            + ", which is neither its own nor adjacent to it, at " + site;

        if (strict) {
            throw new RegionViolationException(message);
        }
        log.record(region.id(), binding.levelKey(), cellX, cellZ, Mode.WRITE, site);
        return false;
    }

    private static boolean ownsNeighbourOf(Region region, long cell) {
        int cellX = RegionSectionPos.x(cell);
        int cellZ = RegionSectionPos.z(cell);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if ((dx != 0 || dz != 0)
                    && region.ownsSection(RegionSectionPos.pack(cellX + dx, cellZ + dz))) {
                    return true;
                }
            }
        }
        return false;
    }

    // With independent region loops a region can always be running, so every main-thread path that
    // touches region-owned state has to lease the region first. This reports the ones that do not.
    public static void reportMainThreadRace(String levelKey, int regionId, long cell,
                                            ViolationLog log, boolean strict) {
        String site = callSite();
        String message = "main thread touched cell " + RegionSectionPos.toString(cell)
            + " while region#" + regionId + " (" + levelKey + ") was still ticking it, at " + site;

        if (strict) {
            throw new RegionViolationException(message);
        }
        log.record(regionId, levelKey, RegionSectionPos.x(cell), RegionSectionPos.z(cell),
            Mode.WRITE, site);
    }

    private static final String SELF = Ownership.class.getName();

    // Skips only this class: skipping the package would hide callers that live in it.
    private static String callSite() {
        return StackWalker.getInstance()
            .walk(frames -> frames
                .filter(f -> !f.getClassName().equals(SELF))
                .findFirst()
                .map(f -> f.getClassName() + "." + f.getMethodName() + ":" + f.getLineNumber())
                .orElse("unknown"));
    }
}
