package org.texboobcat.tessellate.compat.ironsspellbooks;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SharedSpellStateTest {

    @Test
    void expirationsComeInOrder() {
        PriorityQueue<Integer> queue = queue();
        queue.add(30);
        queue.add(10);
        queue.add(20);
        assertEquals(10, queue.peek());
        assertEquals(10, queue.remove());
        assertTrue(queue.remove((Object) 20));
        assertFalse(queue.isEmpty());
        assertEquals(30, queue.remove());
        assertTrue(queue.isEmpty());
    }

    @Test
    void theNextExpirationStaysUntilTheQueueIsCheckedAgain() {
        PriorityQueue<Integer> queue = queue();
        queue.add(1);
        assertFalse(queue.isEmpty());
        queue.remove((Object) 1);
        assertEquals(1, queue.peek());
        assertTrue(queue.isEmpty());
    }

    @Test
    void regionsSummonAndLoseCreaturesTogether() {
        PriorityQueue<Integer> queue = queue();
        HashMap<Integer, Set<Integer>> summons = SharedSpellState.mapOfSets();
        IntStream.range(0, 20_000).parallel().forEach(i -> {
            queue.add(i);
            summons.computeIfAbsent(i % 4, owner -> new HashSet<>()).add(i);
            queue.remove((Object) i);
            for (int other : summons.get(i % 4)) {
                assertEquals(i % 4, other % 4);
            }
            summons.get(i % 4).remove(i);
            if (i % 100 == 0) {
                queue.isEmpty();
            }
        });
        assertTrue(queue.isEmpty());
        assertTrue(summons.values().stream().allMatch(Set::isEmpty));
    }

    @Test
    void setsPutIntoTheMapAreShared() {
        HashMap<String, HashSet<Integer>> tracked = SharedSpellState.mapOfHashSets();
        tracked.put("entity", new HashSet<>(List.of(1, 2)));
        for (int projectile : tracked.get("entity")) {
            tracked.get("entity").add(projectile + 2);
            tracked.get("entity").removeAll(List.of(projectile));
        }
        assertFalse(tracked.get("entity").contains(1));
    }

    @Test
    void shakesAreAddedWhileTheListIsRead() {
        ArrayList<Integer> shakes = SharedSpellState.list();
        shakes.add(1);
        for (int shake : shakes) {
            shakes.add(shake + 1);
        }
        assertTrue(shakes.removeIf(shake -> shake == 1));
        assertEquals(List.of(2), new ArrayList<>(shakes));
    }

    // As before Iron's Spells 3.14.8.
    @Test
    void shakesEndInOneRegionWhileAnotherAddsSome() throws Exception {
        for (int run = 0; run < 100; run++) {
            ArrayList<Integer> shakes = SharedSpellState.list();
            for (int i = 0; i < 1000; i++) {
                shakes.add(i);
            }
            CompletableFuture<Void> adding = CompletableFuture.runAsync(() -> {
                for (int i = 1000; i < 2000; i++) {
                    shakes.add(i);
                }
            });
            for (int i = 0; i < 1000; i += 2) {
                assertTrue(shakes.remove((Object) i));
                shakes.removeAll(List.of(i + 1));
                shakes.stream().forEach(shake -> { });
            }
            adding.join();
            assertEquals(IntStream.range(1000, 2000).boxed().toList(), new ArrayList<>(shakes));
        }
    }

    @Test
    void aNewCreatureStaysWithAnOwnerWhoJustLostTheLast() {
        for (int run = 0; run < 100_000; run++) {
            HashMap<String, Set<Integer>> summons = SharedSpellState.mapOfSets();
            SharedSpellState.addTo(summons, "owner", 1);
            CompletableFuture<Void> losing = CompletableFuture.runAsync(() -> {
                summons.get("owner").remove(1);
                SharedSpellState.removeIfEmpty(summons, "owner");
            });
            SharedSpellState.addTo(summons, "owner", 2);
            losing.join();
            assertEquals(Set.of(2), Set.copyOf(summons.get("owner")));
        }
    }

    @Test
    void aPortalCanLackItsOtherEnd() {
        HashMap<String, HashMap<String, Integer>> cooldowns = SharedSpellState.mapOfMaps();
        cooldowns.computeIfAbsent(null, portal -> new HashMap<>()).put("entity", 10);
        assertNull(cooldowns.get(null));
        assertFalse(cooldowns.containsKey(null));
        assertNull(cooldowns.remove(null));
        cooldowns.computeIfAbsent("portal", portal -> new HashMap<>()).put("entity", 10);
        for (String entity : cooldowns.get("portal").keySet()) {
            cooldowns.get("portal").put(entity + "2", 10);
        }
        assertTrue(cooldowns.get("portal").containsKey("entity2"));
    }

    @Test
    void copiesHaveEverything() {
        HashMap<String, HashSet<Integer>> sets = SharedSpellState.mapOfHashSets();
        sets.putAll(Map.of("a", new HashSet<>(List.of(1))));
        assertEquals(List.of(1), new ArrayList<>(sets.get("a")));
        assertEquals(1, sets.get("a").stream().count());
        assertEquals(1, new HashMap<>(sets).size());
        sets.forEach((key, set) -> set.add(2));
        assertEquals(2, sets.get("a").size());
    }

    private static PriorityQueue<Integer> queue() {
        return SharedSpellState.expirations(new PriorityQueue<Integer>(Comparator.naturalOrder()));
    }

    @Test
    void aMapPutIntoTheMapKeepsWhatItHas() {
        HashMap<String, HashMap<String, Integer>> cooldowns = SharedSpellState.mapOfMaps();
        cooldowns.put("portal", new HashMap<>(java.util.Map.of("player", 5)));
        assertEquals(5, cooldowns.get("portal").get("player"));
    }
}
