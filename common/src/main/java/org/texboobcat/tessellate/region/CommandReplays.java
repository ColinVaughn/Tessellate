package org.texboobcat.tessellate.region;

import java.util.concurrent.TimeUnit;

// Commands deferred from a worker replay behind the full command barrier. Replaying while a
// region overruns would make that barrier wait on it, so the replay waits for regions to go idle
// on their own; the cap stops a region that never catches up from starving the command.
public final class CommandReplays {

    private static final long MAX_HOLD_NANOS = TimeUnit.SECONDS.toNanos(1);

    private CommandReplays() {
    }

    public static void defer(Runnable replay) {
        long queued = System.nanoTime();
        DeferredMainThreadWork.deferWhen(MainThreadBoundaries.Boundary.COMMAND_BARRIER, "commands",
            () -> !RegionWorkers.anyTaskInFlight() || System.nanoTime() - queued >= MAX_HOLD_NANOS,
            replay);
    }
}
