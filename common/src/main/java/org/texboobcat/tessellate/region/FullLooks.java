package org.texboobcat.tessellate.region;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// When each player last checked all entities. Tracked per player, not by tick number: a player
// standing still moves only every 20 ticks and could miss every full look.
final class FullLooks {

    private final int interval;
    private final Map<Object, Integer> last = new ConcurrentHashMap<>();

    FullLooks(int interval) {
        this.interval = interval;
    }

    boolean isDue(Object viewer, int tick) {
        Integer before = this.last.get(viewer);
        if (before != null && tick - before < this.interval) {
            return false;
        }
        this.last.put(viewer, tick);
        return true;
    }

    void forget(Object viewer) {
        this.last.remove(viewer);
    }
}
