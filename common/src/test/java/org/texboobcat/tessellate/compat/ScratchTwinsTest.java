package org.texboobcat.tessellate.compat;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

class ScratchTwinsTest {

    @Test
    void aThreadKeepsItsOwnVectorForASharedOne() throws InterruptedException {
        Vector3d shared = new Vector3d(1.0, 2.0, 3.0);
        Vector3d mine = ScratchTwins.of(shared);
        Vector3d[] theirs = new Vector3d[1];

        Thread thread = new Thread(() -> theirs[0] = ScratchTwins.of(shared).set(7.0));
        thread.start();
        thread.join();

        assertNotSame(shared, mine);
        assertSame(mine, ScratchTwins.of(shared));
        assertNotSame(mine, theirs[0]);
        assertEquals(new Vector3d(1.0, 2.0, 3.0), mine);
        assertEquals(new Vector3d(1.0, 2.0, 3.0), shared);
    }
}
