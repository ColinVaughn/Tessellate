package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SectionLeasesTest {

    // A full conduit reaches 98 blocks, whatever the size of a cell.
    @Test
    void theReachCoversAConduitAtEverySectionSize() {
        assertEquals(7, SectionLeases.reach(0));
        assertEquals(4, SectionLeases.reach(1));
        assertEquals(2, SectionLeases.reach(2));
        assertEquals(1, SectionLeases.reach(3));
        assertEquals(1, SectionLeases.reach(8));
    }

    // Otherwise work on one region would wait for its neighbours, and two workers could meet.
    @Test
    void regionsStayFurtherApartThanAWorkerReaches() {
        for (int shift = 0; shift <= 8; shift++) {
            assertTrue(SectionLeases.mergeRadius(2, shift) >= SectionLeases.reach(shift));
        }
        assertEquals(7, SectionLeases.mergeRadius(2, 0));
        assertEquals(2, SectionLeases.mergeRadius(2, 2), "the default changed");
        assertEquals(16, SectionLeases.mergeRadius(16, 0), "a larger setting was ignored");
    }

    // Cells of 4 chunks, in a row from x = 0 on. Regions merge up to two cells apart.
    @Test
    void aWorkerSharesTheCellsBesideAnotherRegion() {
        Regionizer regions = new Regionizer(2, 2, new RegionizerListener() { });
        regions.queueAddChunk(0, 0);
        regions.queueAddChunk(3 * 4, 0);
        regions.queueAddChunk(40 * 4, 0);
        regions.update();
        Region own = regions.regionForSection(RegionSectionPos.pack(0, 0));
        assertTrue(own != regions.regionForSection(RegionSectionPos.pack(3, 0)));

        assertFalse(isShared(regions, own, 0, 2), "its own cell");
        assertFalse(isShared(regions, own, 1, 2), "beside it");
        assertTrue(isShared(regions, own, 2, 2), "beside another region, which writes there");
        assertTrue(isShared(regions, own, 3, 2), "in another region");
        assertFalse(isShared(regions, own, -2, 2), "as far as it reads");
        assertTrue(isShared(regions, own, -2, 1), "further than it writes");
        assertTrue(isShared(regions, own, -3, 2), "further than it reads");
        assertTrue(isShared(regions, own, 20, 2), "far from any region");
        assertTrue(isShared(regions, own, 40, 2), "in one far away");

        // Where another region's worker can be reading at the same time.
        assertEquals(SectionLeases.Access.OWN, access(regions, own, 1));
        assertEquals(SectionLeases.Access.BETWEEN, access(regions, own, -2));
        assertEquals(SectionLeases.Access.SHARED, access(regions, own, 2));
    }

    private static SectionLeases.Access access(Regionizer regions, Region own, int x) {
        return SectionLeases.access(regions, own, RegionSectionPos.pack(x, 0), 2);
    }

    private static boolean isShared(Regionizer regions, Region own, int x, int radius) {
        return SectionLeases.isShared(regions, own, RegionSectionPos.pack(x, 0), radius);
    }

    @Test
    void aBoxIsWalkedByCellsUnlessTheRegionsAreSmaller() {
        assertFalse(SectionLeases.fewerSectionsThanCells(0, 4, 0, 4, 2500));
        assertTrue(SectionLeases.fewerSectionsThanCells(0, 4, 0, 4, 24));
        // The whole world: the count does not fit an int.
        assertTrue(SectionLeases.fewerSectionsThanCells(-500_000, 500_000, -500_000, 500_000, 2500));
    }
}
