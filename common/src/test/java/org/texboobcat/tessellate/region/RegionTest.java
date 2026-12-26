package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.IntSummaryStatistics;
import java.util.Random;
import java.util.function.IntConsumer;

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
    void everySliceComesUpOnceInARotation() {
        Region r = new Region(1, 2);
        r.setTickDivisor(4);
        int[] ticks = ticksOfMembers(r, 4, pass -> { });
        assertTrue(Arrays.stream(ticks).allMatch(count -> count == 1), Arrays.toString(ticks));
    }

    private static int[] ticksOfMembers(Region region, int passes, IntConsumer beforePass) {
        int[] ticks = new int[300];
        for (int pass = 0; pass < passes; pass++) {
            beforePass.accept(pass);
            for (int member = 0; member < ticks.length; member++) {
                ticks[member] += region.memberInSlice(member, region.currentSlice()) ? 1 : 0;
            }
            region.advanceSlice();
        }
        return ticks;
    }

    @Test
    void aShareGivesEveryMemberTheSameNumberOfTicks() {
        Region r = new Region(1, 2);
        r.setTickShare(0.7);
        assertEquals(2, r.tickDivisor());
        IntSummaryStatistics ticks = Arrays.stream(ticksOfMembers(r, 1000, pass -> { }))
            .summaryStatistics();
        assertEquals(700, ticks.getMin(), 1);
        assertEquals(700, ticks.getMax(), 1);
    }

    @Test
    void slicesOfAShareAreOfTheSameSize() {
        Region r = new Region(1, 2);
        r.setTickShare(0.7);
        for (int pass = 0; pass < 100; pass++) {
            assertEquals(210, Arrays.stream(ticksOfMembers(r, 1, ignored -> { })).sum(), 6);
        }
    }

    @Test
    void nobodyIsLeftOutWhenTheShareChanges() {
        Region r = new Region(1, 2);
        Random random = new Random(3);
        double[] total = new double[1];
        IntSummaryStatistics ticks = Arrays.stream(ticksOfMembers(r, 2000, pass -> {
            r.setTickShare(0.06 + random.nextDouble() * 0.9);
            total[0] += r.tickShare();
        })).summaryStatistics();
        assertEquals(total[0], ticks.getMin(), 1.01);
        assertEquals(total[0], ticks.getMax(), 1.01);
    }

    @Test
    void findsItsSectionsWithinARange() {
        Region r = new Region(1, 2);
        r.addSection(RegionSectionPos.pack(-3, 5));
        assertTrue(r.hasSectionWithin(-3, -3, 5, 5));
        assertTrue(r.hasSectionWithin(-9, 0, 0, 9));
        assertFalse(r.hasSectionWithin(-2, 9, 0, 9));
        assertFalse(r.hasSectionWithin(-9, 0, 6, 9));
        assertFalse(r.hasSectionWithin(-9, -4, 0, 9));
        assertFalse(r.hasSectionWithin(-9, 0, 0, 4));
    }

    @Test
    void paceIsTheShareOfServerTicksWithAFinishedPass() {
        Region r = new Region(1, 2);
        assertEquals(1.0, r.pace(), "a new region is not behind");
        for (int tick = 0; tick < 200; tick++) {
            if (tick % 4 == 0) {
                r.recordTick(1_000_000L);
            }
            r.updatePace();
        }
        assertEquals(0.25, r.pace(), 0.08);
        for (int tick = 0; tick < 200; tick++) {
            r.recordTick(1_000_000L);
            r.updatePace();
        }
        assertEquals(1.0, r.pace(), 0.01);
    }

    // The time was for the share of the region that ticked, which may no longer be the current one.
    @Test
    void theCostOfATickKeepsTheShareItWasMeasuredWith() {
        Region r = new Region(1, 2);
        r.recordTick(40_000_000L, 1.0);
        r.setTickDivisor(4);
        assertEquals(1.0, r.lastTickShare());
        r.recordTick(10_000_000L, 0.25);
        assertEquals(0.25, r.lastTickShare());
    }
}
