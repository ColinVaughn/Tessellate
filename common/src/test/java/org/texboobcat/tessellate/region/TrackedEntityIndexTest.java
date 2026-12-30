package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrackedEntityIndexTest {

    private static final class Thing {
        private int x;
        private int z;
        private boolean everywhere;
        private final Set<Object> viewers = new HashSet<>();
    }

    private final TrackedEntityIndex<Thing> index = new TrackedEntityIndex<>();

    private Thing at(int x, int z) {
        Thing thing = new Thing();
        put(thing, x, z);
        return thing;
    }

    private void put(Thing thing, int x, int z) {
        thing.x = x;
        thing.z = z;
        this.index.put(thing, x, z);
    }

    @Test
    void findsWhatIsNearButNotWhatIsFar() {
        Thing near = at(-9, 9);
        Thing far = at(40, 0);
        assertEquals(List.of(near), this.index.near("viewer", null, 0, 0, 9));
        put(far, 9, -9);
        put(near, -40, 0);
        assertEquals(List.of(far), this.index.near("viewer", null, 0, 0, 9));
    }

    @Test
    void findsWhatTheViewerSeesHoweverFar() {
        Thing thing = at(1000, 1000);
        this.index.see("viewer", thing);
        assertEquals(List.of(thing), this.index.near("viewer", null, 0, 0, 9));
        assertEquals(List.of(), this.index.near("other", null, 0, 0, 9));
        this.index.unsee("viewer", thing);
        assertEquals(List.of(), this.index.near("viewer", null, 0, 0, 9));
    }

    @Test
    void findsWhatIsSeenFromEverywhere() {
        Thing ship = at(0, 0);
        this.index.putEverywhere(ship);
        this.index.see("viewer", ship);
        assertEquals(List.of(ship), this.index.near("viewer", null, 5000, 0, 9));
        put(ship, 5000, 0);
        assertEquals(List.of(), this.index.near("other", null, 0, 0, 9));
    }

    @Test
    void findsTheViewersOwn() {
        Thing own = at(1000, 1000);
        assertEquals(List.of(own), this.index.near("viewer", own, 0, 0, 9));
        put(own, 0, 0);
        assertEquals(List.of(own), this.index.near("viewer", own, 0, 0, 9));
    }

    @Test
    void keepsNothingOfWhatIsGone() {
        Thing thing = at(3, 3);
        this.index.see("viewer", thing);
        this.index.remove(thing);
        this.index.see("viewer", thing);
        assertTrue(this.index.isEmpty());
    }

    @Test
    void missesNothingAndRepeatsNothing() {
        Random random = new Random(5);
        List<Thing> things = new ArrayList<>();
        for (int step = 0; step < 20_000; step++) {
            int action = random.nextInt(10);
            Object viewer = random.nextInt(4);
            if (things.size() < 50 || action == 0) {
                things.add(at(random.nextInt(-60, 60), random.nextInt(-60, 60)));
            } else if (action == 1) {
                Thing gone = things.remove(random.nextInt(things.size()));
                this.index.remove(gone);
            } else {
                change(things.get(random.nextInt(things.size())), viewer, action, random);
            }
            check(things, viewer, random);
        }
        things.forEach(thing -> this.index.remove(thing));
        assertTrue(this.index.isEmpty());
    }

    private void change(Thing thing, Object viewer, int action, Random random) {
        switch (action) {
            case 2 -> {
                thing.everywhere = true;
                this.index.putEverywhere(thing);
            }
            case 3, 4 -> {
                thing.viewers.add(viewer);
                this.index.see(viewer, thing);
            }
            case 5 -> {
                thing.viewers.remove(viewer);
                this.index.unsee(viewer, thing);
            }
            default -> {
                thing.everywhere = false;
                put(thing, random.nextInt(-60, 60), random.nextInt(-60, 60));
            }
        }
    }

    private void check(List<Thing> things, Object viewer, Random random) {
        int x = random.nextInt(-60, 60);
        int z = random.nextInt(-60, 60);
        int radius = random.nextInt(12);
        List<Thing> near = this.index.near(viewer, null, x, z, radius);
        Set<Thing> found = new HashSet<>(near);
        assertEquals(near.size(), found.size(), "found one twice");
        for (Thing thing : things) {
            boolean close = Math.abs(thing.x - x) <= radius && Math.abs(thing.z - z) <= radius;
            if (close || thing.everywhere || thing.viewers.contains(viewer)) {
                assertTrue(found.contains(thing), "missed one");
            } else if (Math.max(Math.abs(thing.x - x), Math.abs(thing.z - z)) > radius + 4) {
                assertFalse(found.contains(thing), "found one that is far away");
            }
        }
    }
}
