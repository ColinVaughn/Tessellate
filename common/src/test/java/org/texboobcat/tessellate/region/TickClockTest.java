package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TickClockTest {

    private static final long MS = 1_000_000L;
    private static final long TICK = 50 * MS;

    private final TickClock clock = new TickClock();

    private long stopAt(long now) {
        return this.clock.stopAt(now, 45 * MS, 25 * MS);
    }

    // A tick whose region wait lasts from 5 ms to waitEnd, with work after it until tickEnd.
    private void tick(long start, long waitEnd, long tickEnd) {
        this.clock.beginTick(start, TICK);
        this.clock.waited(this.clock.tick(), start + 5 * MS, waitEnd, stopAt(start + 2 * MS));
        this.clock.endTick(tickEnd);
    }

    @Test
    void aRegionMayRunUntilTheTickTimeTheServerAimsFor() {
        this.clock.beginTick(1000 * MS, TICK);
        assertEquals(1045 * MS, stopAt(1002 * MS));
    }

    @Test
    void workTheMainThreadDoesAfterwardsIsLeftRoomFor() {
        tick(0, 30 * MS, 38 * MS);
        this.clock.beginTick(1000 * MS, TICK);
        assertEquals(1037 * MS, stopAt(1002 * MS));
    }

    @Test
    void aStopThatTookLongerThanAskedCountsAsWorkAfterwards() {
        // Told to stop at 45, stopped at 48, tick over at 50.
        tick(0, 48 * MS, 50 * MS);
        this.clock.beginTick(1000 * MS, TICK);
        assertEquals(1040 * MS, stopAt(1002 * MS));
    }

    @Test
    void laterWaitsInTheSameTickAreNotCountedAsWork() {
        this.clock.beginTick(0, TICK);
        this.clock.waited(this.clock.tick(), 5 * MS, 20 * MS, 45 * MS);
        this.clock.waited(this.clock.tick(), 22 * MS, 32 * MS, 45 * MS);
        this.clock.endTick(35 * MS);
        this.clock.beginTick(1000 * MS, TICK);
        assertEquals(1040 * MS, stopAt(1002 * MS));
    }

    @Test
    void waitingForARegionStartedInAnEarlierTickSaysNothingAboutThisOne() {
        this.clock.beginTick(0, TICK);
        this.clock.waited(this.clock.tick() - 1, 1 * MS, 2 * MS, 0);
        this.clock.endTick(40 * MS);
        this.clock.beginTick(1000 * MS, TICK);
        assertEquals(1045 * MS, stopAt(1002 * MS));
    }

    @Test
    void aSpikeIsForgottenWithinAboutASecond() {
        tick(0, 10 * MS, 45 * MS);
        this.clock.beginTick(1000 * MS, TICK);
        assertEquals(1027 * MS, stopAt(1002 * MS), "at least the region's share");
        for (int i = 2; i < 25; i++) {
            tick(i * 1000 * MS, i * 1000 * MS + 30 * MS, i * 1000 * MS + 31 * MS);
        }
        this.clock.beginTick(50_000 * MS, TICK);
        long left = 50_045 * MS - stopAt(50_002 * MS);
        assertTrue(left < 4 * MS, "still leaves " + left / MS + " ms");
    }

    @Test
    void regionsKeepTheirShareOfATickTheMainThreadAlreadyFilled() {
        this.clock.beginTick(0, TICK);
        assertEquals(65 * MS, stopAt(40 * MS));
    }

    @Test
    void aFasterTickRateLeavesLessTime() {
        this.clock.beginTick(0, 20 * MS);
        assertEquals(18 * MS, this.clock.stopAt(1 * MS, 45 * MS, 5 * MS));
    }

    // An autosave after the wait, say. It must not leave regions short of time for long.
    @Test
    void oneVeryLongTickCountsAsNoMoreThanAWholeOne() {
        tick(0, 30 * MS, 330 * MS);
        for (int i = 1; i <= 10; i++) {
            tick(i * 1000 * MS, (i * 1000 + 20) * MS, (i * 1000 + 20) * MS);
        }
        this.clock.beginTick(20_000 * MS, TICK);
        long left = stopAt(20_002 * MS) - 20_000 * MS;
        assertTrue(left > 30 * MS, "regions still get only " + left / MS + " ms");
    }

    // While sprinting or stepping, a tick is meant to run completely, however long it takes.
    @Test
    void aTickThatMustRunCompletelyHasNoStopTime() {
        this.clock.beginTick(0, TickClock.WHOLE_TICK);
        assertTrue(stopAt(2 * MS) > 60_000 * MS);
        this.clock.beginTick(1000 * MS, TICK);
        assertEquals(1045 * MS, stopAt(1002 * MS));
    }

    @Test
    void anUnstartedClockStillGivesRegionsTheirShare() {
        assertEquals(1025 * MS, stopAt(1000 * MS));
    }
}
