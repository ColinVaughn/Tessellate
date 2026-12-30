package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.ints.IntList;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class SpawnCountTest {

    @Test
    void entitiesInMissingChunksAreNotCounted() {
        SpawnCount count = new SpawnCount(chunkPos -> null, null);

        count.query(0L, chunk -> fail("there is no chunk"));

        assertTrue(count.isComplete(IntList.of()));
        assertTrue(count.isComplete(IntList.of(0, 0)));
    }

    @Test
    void aCountThatVanillaMadeWithoutUsIsIncomplete() {
        SpawnCount count = new SpawnCount(chunkPos -> null, null);

        assertFalse(count.isComplete(IntList.of(0, 1)));
    }
}
