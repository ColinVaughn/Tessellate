package org.texboobcat.tessellate.compat.immersiveengineering;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HandledEntitiesTest {

    @Test
    void anEntityIsMovedOnceInATick() {
        assertTrue(HandledEntities.add(1, 100L));
        assertFalse(HandledEntities.add(1, 100L));
        assertTrue(HandledEntities.add(2, 100L));
        assertTrue(HandledEntities.add(1, 101L));
    }

    @Test
    void aRegionAtAnotherTimeForgetsNothing() {
        assertTrue(HandledEntities.add(3, 200L));
        CompletableFuture.runAsync(() -> assertTrue(HandledEntities.add(4, 150L)),
            task -> new Thread(task).start()).join();
        assertFalse(HandledEntities.add(3, 200L));
    }
}
