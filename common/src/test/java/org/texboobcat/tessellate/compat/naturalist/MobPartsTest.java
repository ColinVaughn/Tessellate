package org.texboobcat.tessellate.compat.naturalist;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MobPartsTest {

    private static class Level {
        private final Set<Object> naturalist$mobParts =
            Collections.newSetFromMap(new IdentityHashMap<>());
    }

    @Test
    void theSetOfALevelIsReplaced() {
        Level level = new Level();
        MobParts.install(level, Level.class);
        assertInstanceOf(MobParts.class, level.naturalist$mobParts);
    }

    @Test
    void aLevelWithoutNaturalistIsLeftAlone() {
        MobParts.install(new Object(), Object.class);
    }

    @Test
    void partsAreComparedByIdentity() {
        MobParts<Object> parts = new MobParts<>();
        List<Integer> one = List.of(1);
        List<Integer> equal = List.of(1);
        assertTrue(parts.add(one));
        assertFalse(parts.add(one));
        assertTrue(parts.add(equal));
        assertTrue(parts.remove(one));
        assertFalse(parts.contains(one));
        assertTrue(parts.contains(equal));
        assertEquals(1, parts.size());
    }

    @Test
    void searchesGoOnWhilePartsComeAndGo() {
        MobParts<Object> parts = new MobParts<>();
        Object always = new Object();
        parts.add(always);
        CompletableFuture<Void> changes = CompletableFuture.runAsync(() -> {
            for (int i = 0; i < 100_000; i++) {
                Object part = new Object();
                parts.add(part);
                parts.remove(part);
            }
        });
        while (!changes.isDone()) {
            boolean found = false;
            for (Object part : parts) {
                found |= part == always;
            }
            assertTrue(found);
        }
        changes.join();
    }
}
