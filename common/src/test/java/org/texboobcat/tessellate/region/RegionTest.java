package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegionTest {

    @Test
    void newRegionIsEmpty() {
        Region r = new Region(1, 2);
        assertEquals(1, r.id());
        assertEquals(0, r.sectionCount());
        assertTrue(r.sections().isEmpty());
    }

    @Test
    void ownsSectionAfterAdd() {
        Region r = new Region(1, 2);
        r.addSection(RegionSectionPos.pack(4, 4));
        assertTrue(r.ownsSection(RegionSectionPos.pack(4, 4)));
        assertFalse(r.ownsSection(RegionSectionPos.pack(4, 5)));
        assertEquals(1, r.sectionCount());
    }

    @Test
    void sectionViewIsReadOnly() {
        Region r = new Region(1, 2);
        assertThrows(UnsupportedOperationException.class,
            () -> r.sections().add(RegionSectionPos.pack(4, 4)));
    }

    @Test
    void ownsChunkMapsThroughTheShift() {
        Region r = new Region(1, 2);
        r.addSection(RegionSectionPos.pack(0, 0));
        // shift 2: chunks 0..3 land in section 0
        assertTrue(r.ownsChunk(0, 0));
        assertTrue(r.ownsChunk(3, 3));
        assertFalse(r.ownsChunk(4, 0));
        assertFalse(r.ownsChunk(-1, 0));
    }

    @Test
    void removeSectionDropsOwnership() {
        Region r = new Region(1, 2);
        long s = RegionSectionPos.pack(7, 7);
        r.addSection(s);
        r.removeSection(s);
        assertFalse(r.ownsSection(s));
        assertEquals(0, r.sectionCount());
    }

    @Test
    void recordsTheLastTickCost() {
        Region r = new Region(1, 2);
        r.recordTick(1_000_000L);
        r.recordTick(3_000_000L);
        assertEquals(3_000_000L, r.lastTickNanos());
    }

    @Test
    void recordsTheLastExecutionThreadForDiagnostics() {
        Region r = new Region(1, 2);
        r.recordExecutionThread("tessellate-region-7", 7);
        assertEquals("tessellate-region-7", r.lastThreadName());
        assertEquals(7, r.lastWorkerIndex());
    }

    @Test
    void unthrottledRegionRunsEverything() {
        Region r = new Region(1, 2);
        r.advanceSlice();
        assertEquals(-1, r.currentSlice());
    }

    @Test
    void everySliceRunsEvenWhenSkippedOnAlternateTicks() {
        Region r = new Region(1, 2);
        int divisor = 4;
        r.setTickDivisor(divisor);
        java.util.Set<Integer> ran = new java.util.HashSet<>();
        // An overrunning async region: dispatched on even ticks, still busy and skipped on odd.
        // Keyed to the server tick, half of the slices would never run.
        for (int tick = 0; tick < divisor * 4; tick++) {
            r.advanceSlice();
            if (tick % 2 == 0) {
                ran.add(r.currentSlice());
            } else {
                r.markSkipped();
            }
        }
        assertEquals(java.util.Set.of(0, 1, 2, 3), ran);
    }

    @Test
    void skippedSliceRunsOnTheNextDispatch() {
        Region r = new Region(1, 2);
        r.setTickDivisor(8);
        r.advanceSlice();
        int owed = r.currentSlice();
        r.markSkipped();
        r.advanceSlice();
        assertEquals(owed, r.currentSlice());
        r.advanceSlice();
        assertEquals((owed + 1) % 8, r.currentSlice());
    }
}
