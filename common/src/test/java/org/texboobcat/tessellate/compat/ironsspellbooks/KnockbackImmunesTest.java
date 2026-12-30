package org.texboobcat.tessellate.compat.ironsspellbooks;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KnockbackImmunesTest {

    @Test
    void behavesLikeTheMapItReplaces() {
        HashMap<UUID, Integer> immunes = SharedSpellState.knockbackImmunes();
        UUID entity = UUID.randomUUID();
        immunes.put(entity, 100);
        assertTrue(immunes.containsKey(entity));
        assertEquals(100, immunes.get(entity));
        immunes.entrySet().removeIf(entry -> 109 - entry.getValue() >= 10);
        assertTrue(immunes.containsKey(entity));
        immunes.entrySet().removeIf(entry -> 110 - entry.getValue() >= 10);
        assertFalse(immunes.containsKey(entity));
        immunes.put(entity, 111);
        immunes.remove(entity);
        assertFalse(immunes.containsKey(entity));
    }

    @Test
    void regionsHitEntitiesTogether() {
        HashMap<UUID, Integer> immunes = SharedSpellState.knockbackImmunes();
        IntStream.range(0, 200_000).parallel().forEach(tick -> {
            UUID entity = new UUID(0L, tick % 64);
            immunes.entrySet().removeIf(entry -> tick - entry.getValue() >= 10);
            immunes.put(entity, tick);
            if (immunes.containsKey(entity) && tick - immunes.get(entity) <= 1) {
                immunes.remove(entity);
            }
        });
    }

    @Test
    void noRegionLosesWhatAnotherAdds() {
        HashMap<UUID, Integer> immunes = SharedSpellState.knockbackImmunes();
        IntStream.range(0, 50_000).parallel().forEach(i -> {
            immunes.put(new UUID(1L, i), i);
            if (i % 2 == 0) {
                immunes.remove(new UUID(1L, i));
            }
        });
        for (int i = 0; i < 50_000; i++) {
            assertEquals(i % 2 != 0, immunes.containsKey(new UUID(1L, i)));
        }
    }
}
