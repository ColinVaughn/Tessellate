package org.texboobcat.tessellate.compat.quark;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FeedingTroughCollectionsTest {

    private static final int THREADS = 8;

    private static final class Beast {
        volatile boolean removed;
    }

    private static final class Player {
        final AtomicReference<Beast> user = new AtomicReference<>();
    }

    private record Pointer(Player player) {
    }

    private final ConcurrentWeakHashMap<Beast, Pointer> cache = new ConcurrentWeakHashMap<>();
    private final Set<Player> free = new FreePlayers<>();
    private final AtomicInteger made = new AtomicInteger();

    // Mirrors Quark's FeedingTroughModule.modifyTempt.
    private void tempt(Beast animal) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        Iterator<Map.Entry<Beast, Pointer>> entries =
            this.cache.entriesFor(animal, beast -> beast.removed).iterator();
        while (entries.hasNext()) {
            Map.Entry<Beast, Pointer> entry = entries.next();
            Beast beast = entry.getKey();
            assertTrue(beast == animal || beast.removed, "checked an animal of another region");
            if (beast.removed || random.nextInt(4) == 0) {
                Player player = entry.getValue().player();
                entries.remove();
                assertTrue(player.user.compareAndSet(beast, null), "released twice");
                this.free.add(player);
            }
        }
        if (this.cache.get(animal) == null) {
            Player player = this.freeOrNew();
            assertTrue(player.user.compareAndSet(null, animal), "two animals got one player");
            if (random.nextInt(3) == 0) {
                assertTrue(player.user.compareAndSet(animal, null));
                return;
            }
            this.cache.put(animal, new Pointer(player));
            this.free.remove(player);
        }
    }

    private Player freeOrNew() {
        Optional<Player> any = this.free.stream().findAny();
        if (any.isPresent()) {
            return any.get();
        }
        Player player = new Player();
        this.made.incrementAndGet();
        this.free.add(player);
        return player;
    }

    @Test
    void everyAnimalHasAPlayerOfItsOwn() throws Exception {
        int herd = 16;
        ExecutorService threads = Executors.newFixedThreadPool(THREADS);
        try {
            CyclicBarrier start = new CyclicBarrier(THREADS);
            List<Future<?>> regions = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                regions.add(threads.submit(() -> {
                    start.await();
                    Beast[] beasts = new Beast[herd];
                    for (int tick = 0; tick < 20_000; tick++) {
                        int at = tick % herd;
                        if (beasts[at] == null || tick % 97 == 0) {
                            if (beasts[at] != null) {
                                beasts[at].removed = true;
                            }
                            beasts[at] = new Beast();
                        }
                        this.tempt(beasts[at]);
                    }
                    return null;
                }));
            }
            for (Future<?> region : regions) {
                region.get();
            }
        } finally {
            threads.shutdownNow();
        }
        assertTrue(this.made.get() <= 4 * THREADS * herd, this.made + " players made");
    }

    @Test
    void aPlayerThatIsNotKeptIsOfferedAgain() {
        Player first = this.freeOrNew();
        assertSame(first, this.freeOrNew());
        this.free.remove(first);
        assertNotSame(first, this.freeOrNew());
    }

    @Test
    void releasedPlayersTakeTurns() {
        Player first = this.freeOrNew();
        this.free.remove(first);
        Player second = this.freeOrNew();
        this.free.remove(second);
        this.free.add(first);
        this.free.add(second);
        assertSame(first, this.freeOrNew());
        this.free.remove(first);
        this.free.add(first);
        assertSame(second, this.freeOrNew());
    }

    @Test
    void anAnimalSeesItsOwnEntryAndThoseOfRemovedAnimals() {
        Beast own = new Beast();
        Beast other = new Beast();
        Beast gone = new Beast();
        gone.removed = true;
        for (Beast beast : List.of(own, other, gone)) {
            this.cache.put(beast, new Pointer(new Player()));
        }
        Set<Beast> seen = new HashSet<>();
        this.cache.entriesFor(own, beast -> beast.removed).forEach(entry -> seen.add(entry.getKey()));
        assertEquals(Set.of(own, gone), seen);
        assertFalse(this.cache.containsKey(gone));
        assertTrue(this.cache.containsKey(own));

        Iterator<Map.Entry<Beast, Pointer>> entries =
            this.cache.entriesFor(own, beast -> beast.removed).iterator();
        entries.next();
        entries.remove();
        assertEquals(Set.of(other), this.cache.keySet());
    }
}
