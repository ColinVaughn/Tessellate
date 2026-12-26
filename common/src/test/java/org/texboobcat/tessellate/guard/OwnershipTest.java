package org.texboobcat.tessellate.guard;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.texboobcat.tessellate.region.Region;
import org.texboobcat.tessellate.region.RegionSectionPos;
import org.texboobcat.tessellate.region.Regionizer;
import org.texboobcat.tessellate.region.RegionizerListener;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OwnershipTest {

    private ViolationLog log;

    @BeforeEach
    void setUp() {
        log = new ViolationLog();
        RegionThreadContext.clear();
    }

    @AfterEach
    void tearDown() {
        RegionThreadContext.clear();
    }

    // Matches ChunkPos.asLong: x low, z high.
    private static long chunk(int x, int z) {
        return ((long) z << 32) | (x & 0xFFFFFFFFL);
    }

    // Built through the regionizer, as section ownership is package-private.
    private static Region regionOwningOrigin() {
        Regionizer regionizer = new Regionizer(2, 2, RegionizerListener.NOOP);
        regionizer.queueAddChunk(0, 0);
        regionizer.update();
        return regionizer.regionForChunk(0, 0);
    }

    @Test
    void mainThreadIsAlwaysAllowed() {
        assertNull(RegionThreadContext.current());
        assertTrue(Ownership.check("overworld", chunk(999, 999), Ownership.Mode.WRITE, log, false));
        assertEquals(0, log.total());
    }

    @Test
    void regionOwningTheChunkIsAllowed() {
        RegionThreadContext.enter(regionOwningOrigin(), "overworld");

        assertTrue(Ownership.check("overworld", chunk(0, 0), Ownership.Mode.WRITE, log, false));
        assertTrue(Ownership.check("overworld", chunk(3, 3), Ownership.Mode.WRITE, log, false));
        assertEquals(0, log.total());
    }

    @Test
    void readOfAnUnownedChunkIsAllowed() {
        RegionThreadContext.enter(regionOwningOrigin(), "overworld");

        assertTrue(Ownership.check("overworld", chunk(100, 100), Ownership.Mode.READ, log, false));
        assertEquals(0, log.total());
    }

    @Test
    void writeToAnUnownedChunkIsAViolation() {
        RegionThreadContext.enter(regionOwningOrigin(), "overworld");

        assertFalse(Ownership.check("overworld", chunk(100, 100), Ownership.Mode.WRITE, log, false));
        assertEquals(1, log.total());
    }

    @Test
    void anyAccessToAnotherDimensionIsAViolation() {
        RegionThreadContext.enter(regionOwningOrigin(), "overworld");

        assertFalse(Ownership.check("the_nether", chunk(0, 0), Ownership.Mode.WRITE, log, false));
        assertFalse(Ownership.check("the_nether", chunk(0, 0), Ownership.Mode.READ, log, false));
        assertEquals(2, log.total());
    }

    @Test
    void strictModeThrows() {
        RegionThreadContext.enter(regionOwningOrigin(), "overworld");

        assertThrows(RegionViolationException.class,
            () -> Ownership.check("overworld", chunk(100, 100), Ownership.Mode.WRITE, log, true));
    }

    @Test
    void exitRestoresMainThreadSemantics() {
        RegionThreadContext.enter(regionOwningOrigin(), "overworld");
        RegionThreadContext.exit();

        assertNull(RegionThreadContext.current());
        assertTrue(Ownership.check("overworld", chunk(100, 100), Ownership.Mode.WRITE, log, false));
    }

    @Test
    void violationLogDeduplicatesBySite() {
        RegionThreadContext.enter(regionOwningOrigin(), "overworld");

        for (int i = 0; i < 50; i++) {
            Ownership.check("overworld", chunk(100, 100), Ownership.Mode.WRITE, log, false);
        }
        assertEquals(50, log.total());
        assertEquals(1, log.distinctSites(), "identical call sites collapse to one recorded entry");
        assertEquals(50, log.entries().get(0).count());
    }

    @Test
    void violationLogRecordsTheOffendingRegionAndChunk() {
        Region region = regionOwningOrigin();
        RegionThreadContext.enter(region, "overworld");

        Ownership.check("overworld", chunk(100, 100), Ownership.Mode.WRITE, log, false);

        ViolationLog.Entry entry = log.entries().get(0);
        assertEquals(region.id(), entry.regionId());
        assertEquals("overworld", entry.levelKey());
        assertEquals(100, entry.chunkX());
        assertEquals(100, entry.chunkZ());
        assertEquals(Ownership.Mode.WRITE, entry.mode());
        assertTrue(entry.count() >= 1);
        assertTrue(entry.site().contains("OwnershipTest"),
            "call site should name the caller, not the guard package, but was: " + entry.site());
    }

    @Test
    void contextIsPerThread() throws Exception {
        RegionThreadContext.enter(regionOwningOrigin(), "overworld");

        boolean[] otherThreadSawMainThread = new boolean[1];
        Thread other = new Thread(() -> otherThreadSawMainThread[0] = RegionThreadContext.onMainThread());
        other.start();
        other.join();

        assertTrue(otherThreadSawMainThread[0], "a region binding must not leak to another thread");
        assertFalse(RegionThreadContext.onMainThread());
    }

    @Test
    void nestedExitRestoresTheOuterBinding() {
        Regionizer regionizer = new Regionizer(2, 2, RegionizerListener.NOOP);
        regionizer.queueAddChunk(0, 0);
        regionizer.queueAddChunk(400, 400);
        regionizer.update();
        Region outer = regionizer.regionForChunk(0, 0);
        Region inner = regionizer.regionForChunk(400, 400);

        RegionThreadContext.enter(outer, "minecraft:overworld");
        RegionThreadContext.enter(inner, "minecraft:overworld");
        assertSame(inner, RegionThreadContext.current());
        RegionThreadContext.exit();
        assertSame(outer, RegionThreadContext.current());
        RegionThreadContext.exit();
        assertNull(RegionThreadContext.currentBinding());
    }

    // Exactly one ring of spill is allowed. Less would report every entity that walks over a cell
    // boundary, and more would miss real violations.

    private static long cell(int x, int z) {
        return RegionSectionPos.pack(x, z);
    }

    @Test
    void mainThreadMayWriteAnyCell() {
        assertTrue(Ownership.checkRegionCell(cell(1000, 1000), log, false));
        assertEquals(0L, log.total());
    }

    @Test
    void aRegionMayWriteItsOwnCell() {
        Region region = regionOwningOrigin();
        RegionThreadContext.enter(region, "minecraft:overworld");

        assertTrue(Ownership.checkRegionCell(cell(0, 0), log, false));
        assertEquals(0L, log.total());
    }

    @Test
    void aRegionMayWriteOneCellBeyondItsOwn() {
        // An entity can step across a cell boundary into any of the eight neighbors.
        Region region = regionOwningOrigin();
        RegionThreadContext.enter(region, "minecraft:overworld");

        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                assertTrue(Ownership.checkRegionCell(cell(dx, dz), log, false),
                    "neighbor [" + dx + ", " + dz + "] should be writable");
            }
        }
        assertEquals(0L, log.total());
    }

    @Test
    void aRegionMayNotWriteTwoCellsBeyondItsOwn() {
        // Two cells out is further than an entity moves in one tick.
        Region region = regionOwningOrigin();
        RegionThreadContext.enter(region, "minecraft:overworld");

        assertFalse(Ownership.checkRegionCell(cell(2, 0), log, false));
        assertFalse(Ownership.checkRegionCell(cell(0, -2), log, false));
        assertFalse(Ownership.checkRegionCell(cell(2, 2), log, false));
        assertEquals(3L, log.total());
    }

    @Test
    void strictModeThrowsInsteadOfLogging() {
        Region region = regionOwningOrigin();
        RegionThreadContext.enter(region, "minecraft:overworld");

        assertThrows(RegionViolationException.class,
            () -> Ownership.checkRegionCell(cell(9, 9), log, true));
        assertEquals(0L, log.total(), "strict mode throws rather than recording");
    }

    @Test
    void violationNamesTheCellAndTheRegion() {
        Region region = regionOwningOrigin();
        RegionThreadContext.enter(region, "minecraft:overworld");

        Ownership.checkRegionCell(cell(5, -7), log, false);

        assertEquals(1, log.entries().size());
        ViolationLog.Entry entry = log.entries().get(0);
        assertEquals(region.id(), entry.regionId());
        assertEquals("minecraft:overworld", entry.levelKey());
        assertEquals(5, entry.chunkX());
        assertEquals(-7, entry.chunkZ());
        assertEquals(Ownership.Mode.WRITE, entry.mode());
    }

    @Test
    void repeatedViolationsFromOneSiteCollapse() {
        Region region = regionOwningOrigin();
        RegionThreadContext.enter(region, "minecraft:overworld");

        for (int i = 0; i < 5; i++) {
            Ownership.checkRegionCell(cell(20, 20), log, false);
        }
        assertEquals(5L, log.total());
        assertEquals(1, log.distinctSites(), "one call site should not produce five entries");
    }
}
