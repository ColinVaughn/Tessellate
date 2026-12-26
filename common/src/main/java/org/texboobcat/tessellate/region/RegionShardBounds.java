package org.texboobcat.tessellate.region;

// Which shards a bounding-box query has to visit. One cell too few silently omits the entities in
// it. Free of Minecraft types for unit tests.
public final class RegionShardBounds {

    // EntitySectionStorage.forEachAccessibleNonEmptySection expands the box by 2 blocks in x and z,
    // so the choice of shards has to as well.
    public static final double HORIZONTAL_MARGIN = 2.0;

    private RegionShardBounds() {
    }

    // As SectionPos.posToSectionCoord. Floors and shifts rather than divides: block -1 is in
    // section -1.
    public static int sectionCoord(double blockPos) {
        return (int) Math.floor(blockPos) >> 4;
    }

    // A section coordinate is a chunk coordinate, so this is the regionizer's mapping.
    public static int cellCoord(int sectionCoord, int sectionShift) {
        return sectionCoord >> sectionShift;
    }

    public static int minCell(double blockMin, int sectionShift) {
        return cellCoord(sectionCoord(blockMin - HORIZONTAL_MARGIN), sectionShift);
    }

    public static int maxCell(double blockMax, int sectionShift) {
        return cellCoord(sectionCoord(blockMax + HORIZONTAL_MARGIN), sectionShift);
    }

    // Bounds for a box handed to one shard. EntitySectionStorage expands them by the margin
    // again, producing exactly this cell's first and last section.
    public static double minQueryBlock(int cell, int sectionShift) {
        return ((long) cell << (sectionShift + 4)) + HORIZONTAL_MARGIN;
    }

    public static double maxQueryBlock(int cell, int sectionShift) {
        return Math.nextDown((((long) cell + 1L) << (sectionShift + 4)) - HORIZONTAL_MARGIN);
    }

}
