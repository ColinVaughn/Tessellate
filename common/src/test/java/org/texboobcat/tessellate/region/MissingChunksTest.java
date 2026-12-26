package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MissingChunksTest {

    @Test
    void onlyTheChunksAlongAnEntitysWayAreOnIt() {
        // Flies from chunk 0 to chunk 5, and was stopped there.
        for (int chunk = -1; chunk <= 6; chunk++) {
            assertTrue(MissingChunks.isOnTheWay(chunk, 8.0, 88.0, 0.0), "chunk " + chunk);
        }
        assertFalse(MissingChunks.isOnTheWay(-2, 8.0, 88.0, 0.0));
        assertFalse(MissingChunks.isOnTheWay(7, 8.0, 88.0, 0.0));
        // Has yet to move there, or is on its way back.
        assertTrue(MissingChunks.isOnTheWay(-5, 8.0, 8.0, -80.0));
        assertFalse(MissingChunks.isOnTheWay(2, 8.0, 8.0, -80.0));
    }

    @Test
    void anEntityThatStaysReachesOnlyTheChunksNextToIt() {
        assertTrue(MissingChunks.isOnTheWay(-1, 0.0, 0.0, 0.0));
        assertTrue(MissingChunks.isOnTheWay(1, 0.0, 0.0, 0.0));
        assertFalse(MissingChunks.isOnTheWay(2, 0.0, 0.0, 0.0));
        assertFalse(MissingChunks.isOnTheWay(0, 0.0, Double.NaN, 0.0));
    }

    @Test
    void theMainThreadChecksAsUsual() {
        assertTrue(MissingChunks.remembering(() -> true));
    }
}
