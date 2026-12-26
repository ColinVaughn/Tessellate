package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Two regions at the smallest distance the default settings allow, and the cell between them.
class UnownedCellsTest {

    private static final long GAP = RegionSectionPos.pack(1, 0);

    private final Regionizer regionizer = new Regionizer(2, 2, new RegionizerTest.Recorder());
    private final IntOpenHashSet running = new IntOpenHashSet();
    private final UnownedCells cells;
    private final Region west;
    private final Region east;
    private long tick;

    UnownedCellsTest() {
        this.regionizer.queueAddChunk(0, 0);
        this.regionizer.queueAddChunk(12, 0);
        this.regionizer.update();
        this.west = this.regionizer.regionForChunk(0, 0);
        this.east = this.regionizer.regionForChunk(12, 0);
        this.cells = new UnownedCells(this.regionizer, this.running::contains);
    }

    @Test
    void aCellTicksBesideIdleRegionsAndHoldsNone() {
        assertTrue(mayTick());
        assertFalse(holds(this.west) || holds(this.east));
    }

    @Test
    void aCellFarFromTheRunningRegionTicks() {
        this.running.add(this.west.id());
        this.cells.beginTick(++this.tick);
        assertTrue(this.cells.mayTick(RegionSectionPos.pack(50, 0)));
        assertFalse(holds(this.west));
    }

    // Its searches reach the second region as well as the one it touches.
    @Test
    void aCellWaitsForEveryRegionItsBlockEntitiesCanReach() {
        this.running.add(this.east.id());
        assertFalse(mayTick());
        this.running.clear();
        this.running.add(this.west.id());
        assertFalse(mayTick());
    }

    // It finishes between the check and the claim, every time: only holding it back lets the
    // cell tick at all.
    @Test
    void aRegionDoesNotStartAgainUntilTheCellHasTicked() {
        this.running.add(this.west.id());
        assertFalse(mayTick());
        this.running.clear();
        assertTrue(holds(this.west), "it could start again before the cell had its turn");
        assertFalse(holds(this.east), "an idle region was held back");
        assertTrue(mayTick());
        assertFalse(holds(this.west));
    }

    @Test
    void theAnswerHoldsForTheWholeServerTick() {
        this.running.add(this.west.id());
        assertFalse(mayTick());
        this.running.clear();
        assertFalse(this.cells.mayTick(GAP), "half of the block entities would tick");
        assertTrue(mayTick());
        this.running.add(this.west.id());
        assertTrue(this.cells.mayTick(GAP));
    }

    @Test
    void aFastRegionIsNeverHeldForASlowNeighbour() {
        this.running.add(this.east.id());
        for (int i = 0; i < 10 * UnownedCells.PATIENCE_TICKS; i++) {
            assertFalse(mayTick());
            assertFalse(holds(this.west), "tick " + i);
        }
    }

    // One region is always running when the other is done, unless one of them waits.
    @Test
    void regionsThatTakeTurnsRunningStillLetTheCellTick() {
        int[] left = new int[2];
        Region[] regions = {this.west, this.east};
        int cellTicks = 0;
        int longestGap = 0;
        int gap = 0;
        int[] runs = new int[2];
        left[1] = 2;
        this.running.add(this.east.id());
        for (int i = 0; i < 1000; i++) {
            gap++;
            if (mayTick()) {
                cellTicks++;
                longestGap = Math.max(longestGap, gap);
                gap = 0;
            }
            for (int r = 0; r < 2; r++) {
                if (left[r] == 0 && !holds(regions[r])) {
                    left[r] = 4;
                    runs[r]++;
                    this.running.add(regions[r].id());
                }
            }
            for (int r = 0; r < 2; r++) {
                if (left[r] > 0 && --left[r] == 0) {
                    this.running.remove(regions[r].id());
                }
            }
        }
        assertTrue(cellTicks > 0, "the cell never ticked");
        assertTrue(longestGap <= UnownedCells.PATIENCE_TICKS + 10, "it waited " + longestGap);
        // 250 at most: each run takes four ticks.
        assertTrue(Math.min(runs[0], runs[1]) >= 190, "the regions lost too much: "
            + runs[0] + " and " + runs[1] + " runs");
    }

    // Neither can finish while the other is held, so patience runs out in both directions.
    @Test
    void aRegionLosesAtMostHalfItsTicksToAStuckNeighbour() {
        this.running.add(this.west.id());
        this.running.add(this.east.id());
        assertFalse(mayTick());
        this.running.remove(this.west.id());
        int held = 0;
        int ticks = 20 * UnownedCells.PATIENCE_TICKS;
        for (int i = 0; i < ticks; i++) {
            assertFalse(mayTick());
            if (holds(this.west)) {
                held++;
            }
        }
        assertTrue(held > 0 && held <= ticks / 2, "held for " + held + " of " + ticks);
    }

    // The wait belongs to the cell, so it survives the regions being replaced.
    @Test
    void waitingIsNotForgottenWhenRegionsMerge() {
        this.running.add(this.west.id());
        this.running.add(this.east.id());
        for (int i = 0; i <= UnownedCells.PATIENCE_TICKS; i++) {
            assertFalse(mayTick());
        }
        this.running.clear();
        this.regionizer.queueAddChunk(24, 0);
        this.regionizer.queueAddChunk(20, 0);
        this.regionizer.update();
        assertTrue(mayTick());
    }

    @Test
    void aCellNobodyAsksAboutHoldsNothing() {
        this.running.add(this.west.id());
        assertFalse(mayTick());
        this.running.clear();
        this.cells.beginTick(++this.tick);
        assertFalse(holds(this.west), "a removed block entity still held the region back");
    }

    // After a fallback to serial ticking no tick begins here any more, and pistons ask for good.
    @Test
    void aCellWaitsOnlyInTheTickThatRefusedIt() {
        this.running.add(this.west.id());
        assertFalse(mayTick());
        assertTrue(this.cells.isWaiting(this.tick, GAP));
        assertFalse(this.cells.isWaiting(this.tick + 1, GAP), "it would wait for ever");
    }

    // A beacon at the edge of its cell must not search cells whose region was never asked about:
    // the search would wait for that region.
    @Test
    void theRadiusCoversEveryCellABeaconsSearchWaitsFor() {
        for (int shift = 0; shift <= 8; shift++) {
            int cellBlocks = 16 << shift;
            // The margin is added by the bounds as well.
            int farthest = RegionShardBounds.maxCell(cellBlocks - 1 + 50.0, shift)
                + SectionLeases.reach(shift);
            assertTrue(UnownedCells.radius(shift) >= farthest,
                "shift " + shift + ": " + UnownedCells.radius(shift) + " < " + farthest);
        }
        assertEquals(3, UnownedCells.radius(2), "the default section size");
    }

    private boolean mayTick() {
        this.cells.beginTick(++this.tick);
        return this.cells.mayTick(GAP);
    }

    private boolean holds(Region region) {
        return this.cells.holds(region.id());
    }
}
