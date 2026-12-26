package org.texboobcat.tessellate.region;

// For block entities that act only on game ticks divisible by some period: beacons, conduits,
// daylight detectors, trial spawners and vaults.
//
// A region's block entities do not tick in every game tick: a throttled region ticks each one every
// second to sixteenth tick, and one that overruns skips ticks. If that pattern lines up with the
// period, such a block entity never acts at all. So one that missed its turn is shown the time of
// that turn when it next ticks.
public final class PeriodicTurns {

    // The value of lastTick before the first tick.
    public static final long NEVER = Long.MIN_VALUE;

    // Something that remembers its last tick.
    public interface Keeper {
        // Once or more in every tick, before asking for a turn.
        void tessellate$beginTick(long now);

        // Begins the tick as well.
        long tessellate$turnTime(long now, int period, long offset);
    }

    private PeriodicTurns() {
    }

    // The game time to act on: the latest turn after lastTick, or now if there was none. A turn is
    // a time with (time + offset) divisible by period.
    public static long gameTime(long now, long lastTick, int period, long offset) {
        if (lastTick == NEVER || lastTick >= now) {
            return now;
        }
        long turn = now - Math.floorMod(now + offset, period);
        return turn > lastTick ? turn : now;
    }
}
