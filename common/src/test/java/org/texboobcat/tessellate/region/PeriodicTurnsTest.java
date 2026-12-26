package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PeriodicTurnsTest {

    private static final int BEACON = 80;

    @Test
    void aBlockEntityThatTicksEveryGameTickSeesTheRealTime() {
        for (long now = 1; now <= 400; now++) {
            assertEquals(now, PeriodicTurns.gameTime(now, now - 1, BEACON, 0L));
        }
    }

    @Test
    void aMissedTurnIsTakenAtTheNextTickAndOnlyOnce() {
        assertEquals(160L, PeriodicTurns.gameTime(163L, 159L, BEACON, 0L));
        assertEquals(164L, PeriodicTurns.gameTime(164L, 163L, BEACON, 0L));
        // Several missed turns are one turn: effects do not stack.
        assertEquals(400L, PeriodicTurns.gameTime(470L, 100L, BEACON, 0L));
    }

    @Test
    void theFirstTickAndATimeThatRanBackwardsChangeNothing() {
        assertEquals(163L, PeriodicTurns.gameTime(163L, PeriodicTurns.NEVER, BEACON, 0L));
        assertEquals(163L, PeriodicTurns.gameTime(163L, 500L, BEACON, 0L));
        assertEquals(163L, PeriodicTurns.gameTime(163L, 163L, BEACON, 0L));
    }

    // Trial spawners offset their turns by their position, which can be negative.
    @Test
    void turnsCanBeOffset() {
        for (long offset : new long[] {7L, -7L, -123_456_789L}) {
            long seen = PeriodicTurns.gameTime(1000L, 980L, 20, offset);
            assertEquals(0L, (offset + seen) % 20L, "offset " + offset);
        }
    }

    // The throttle ticks a block entity every divisor-th tick and every divisor divides 80, so
    // three in four beacons of a region at a quarter rate never saw a turn.
    @Test
    void everyBeaconOfAThrottledRegionTakesEveryTurn() {
        for (int divisor = 1; divisor <= 16; divisor *= 2) {
            for (int slice = 0; slice < divisor; slice++) {
                long last = PeriodicTurns.NEVER;
                int turns = 0;
                for (long now = 1; now <= 1700; now++) {
                    if (now % divisor != slice) {
                        continue;
                    }
                    if (PeriodicTurns.gameTime(now, last, BEACON, 0L) % BEACON == 0L) {
                        turns++;
                    }
                    last = now;
                }
                assertEquals(21, turns, "divisor " + divisor + ", slice " + slice);
            }
        }
    }
}
