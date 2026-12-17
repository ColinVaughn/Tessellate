package org.texboobcat.tessellate.region;

import java.util.function.BooleanSupplier;

// Worker teleports are normally deferred to the main thread, but randomTeleport moves the entity
// and then checks the new spot for collisions and liquid. Deferred, that check saw the old spot,
// so endermen landed in blocks. In-region random teleports therefore run inline under this marker.
public final class InlineTeleports {

    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    private InlineTeleports() {
    }

    public static boolean active() {
        return DEPTH.get()[0] > 0;
    }

    public static boolean run(BooleanSupplier teleport) {
        int[] depth = DEPTH.get();
        depth[0]++;
        try {
            return teleport.getAsBoolean();
        } finally {
            depth[0]--;
        }
    }
}
