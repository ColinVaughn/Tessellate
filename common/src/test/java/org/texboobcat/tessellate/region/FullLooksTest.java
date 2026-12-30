package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FullLooksTest {

    @Test
    void aPlayerWhoHardlyMovesGetsThemToo() {
        FullLooks looks = new FullLooks(200);
        int full = 0;
        for (int tick = 7; tick < 2007; tick += 20) {
            full += looks.isDue("idle", tick) ? 1 : 0;
        }
        assertEquals(10, full);
    }

    @Test
    void oneIsEnoughUntilTheNext() {
        FullLooks looks = new FullLooks(200);
        assertTrue(looks.isDue("player", 5));
        assertFalse(looks.isDue("player", 5));
        assertFalse(looks.isDue("player", 204));
        assertTrue(looks.isDue("other", 204));
        assertTrue(looks.isDue("player", 205));
        looks.forget("player");
        assertTrue(looks.isDue("player", 206));
    }
}
