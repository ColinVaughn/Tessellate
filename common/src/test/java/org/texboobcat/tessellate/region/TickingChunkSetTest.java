package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TickingChunkSetTest {

    private static long[] sorted(long[] positions) {
        long[] copy = positions.clone();
        Arrays.sort(copy);
        return copy;
    }

    @Test
    void itHasTheChunksThatStartedToTickAndNotThoseThatStopped() {
        TickingChunkSet set = new TickingChunkSet();
        assertTrue(set.changed(1L, true));
        assertTrue(set.changed(2L, true));
        assertTrue(set.changed(3L, true));
        assertFalse(set.changed(3L, true));
        assertTrue(set.changed(2L, false));
        assertFalse(set.changed(9L, false));

        assertArrayEquals(new long[] {1L, 3L}, sorted(set.positions()));
    }

    @Test
    void thePositionsAreOnlyCopiedAfterAChange() {
        TickingChunkSet set = new TickingChunkSet();
        set.changed(1L, true);
        long[] first = set.positions();

        set.changed(1L, true);
        set.changed(7L, false);
        set.forget(new LongArrayList(new long[] {8L}));
        assertSame(first, set.positions());

        set.changed(2L, true);
        assertArrayEquals(new long[] {1L, 2L}, sorted(set.positions()));
    }

    @Test
    void chunksThatDoNotTickAfterAllAreForgotten() {
        TickingChunkSet set = new TickingChunkSet();
        set.changed(1L, true);
        set.changed(2L, true);

        set.forget(new LongArrayList(new long[] {1L}));

        assertArrayEquals(new long[] {2L}, set.positions());
    }
}
