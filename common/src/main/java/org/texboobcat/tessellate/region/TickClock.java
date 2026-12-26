package org.texboobcat.tessellate.region;

import java.util.concurrent.TimeUnit;

// Decides when a region that started this tick has to stop for the main thread. The main thread
// needs a region with players in it to be still once per tick, and has more to do afterwards, so
// the region gets the tick time the server aims for less that work. Main thread only.
final class TickClock {

    // The length of a tick that has to be complete, however long it takes.
    static final long WHOLE_TICK = Long.MAX_VALUE;
    private static final long NO_STOP = TimeUnit.HOURS.toNanos(1);

    // Regions stop a little before a tick is due, also when the tick rate was raised.
    private static final double USABLE_TICK = 0.9;

    private long tick;
    private boolean started;
    private long tickStart;
    private long nanosPerTick;
    // When the main thread went on after its first wait this tick, and how long it waited since.
    private boolean waitedThisTick;
    private long wentOnAt;
    private long laterWaits;
    private long workAfterwards;

    long tick() {
        return this.tick;
    }

    void beginTick(long now, long tickLength) {
        this.tick++;
        this.started = true;
        this.tickStart = now;
        this.nanosPerTick = tickLength;
        this.waitedThisTick = false;
        this.laterWaits = 0L;
    }

    // The main thread waited for a region that got its turn in regionTick. Overrunning stopAt
    // counts as work: the next stop has to come that much earlier.
    void waited(long regionTick, long from, long until, long stopAt) {
        if (regionTick != this.tick) {
            return;
        }
        if (this.waitedThisTick) {
            this.laterWaits += until - from;
            return;
        }
        this.waitedThisTick = true;
        this.wentOnAt = Math.max(from, Math.min(until, stopAt));
    }

    // Follows a rise at once and a fall slowly, so that uneven ticks do not overrun.
    void endTick(long now) {
        if (!this.waitedThisTick || this.nanosPerTick == WHOLE_TICK) {
            return;
        }
        // Capped, or a single autosave would leave regions short of time for a second.
        long work = Math.min(this.nanosPerTick,
            Math.max(0L, now - this.wentOnAt - this.laterWaits));
        this.workAfterwards = work >= this.workAfterwards
            ? work
            : this.workAfterwards - (this.workAfterwards - work) / 8;
    }

    // share: what a region gets however late it is in the tick.
    long stopAt(long now, long targetNanos, long share) {
        if (this.started && this.nanosPerTick == WHOLE_TICK) {
            return now + NO_STOP;
        }
        long earliest = now + share;
        if (!this.started) {
            return earliest;
        }
        long target = Math.min(targetNanos, (long) (this.nanosPerTick * USABLE_TICK));
        return Math.max(earliest, this.tickStart + target - this.workAfterwards);
    }
}
