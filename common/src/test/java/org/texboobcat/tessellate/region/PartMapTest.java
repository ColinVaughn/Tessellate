package org.texboobcat.tessellate.region;

import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PartMapTest {

    private static final class TestPart implements PartIndex.Part {
        private volatile AABB box;
        private volatile PartIndex.Place place;

        TestPart(AABB box) {
            this.box = box;
        }

        void moveTo(AABB box) {
            this.box = box;
            PartIndex.Place place = this.place;
            if (place != null) {
                place.moved(box);
            }
        }

        @Override
        public AABB getBoundingBox() {
            return this.box;
        }

        @Override
        public PartIndex.Place tessellate$place() {
            return this.place;
        }

        @Override
        public void tessellate$setPlace(PartIndex.Place place) {
            this.place = place;
        }
    }

    private static <T extends PartIndex.Part> List<T> find(PartMap<T> map, AABB box) {
        return PartMap.near(map.values(), box).stream()
            .filter(part -> part.getBoundingBox().intersects(box)).toList();
    }

    private static AABB randomBox(Random random) {
        double[] sizes = {0.5, 3.0, 20.0, 60.0, 400.0, 1.0E9};
        double range = random.nextInt(10) == 0 ? 3.0E9 : 300.0;
        double x = (random.nextDouble() - 0.5) * range;
        double z = (random.nextDouble() - 0.5) * range;
        double y = random.nextDouble() * 50.0;
        int most = random.nextInt(8) == 0 ? sizes.length : 4;
        return new AABB(x, y, z, x + sizes[random.nextInt(most)], y + 30.0,
            z + sizes[random.nextInt(most)]);
    }

    @Test
    void aSearchFindsWhatTouchesItOnce() {
        Random random = new Random(1);
        PartMap<TestPart> map = new PartMap<>();
        List<TestPart> parts = new ArrayList<>();
        for (int step = 0; step < 60_000; step++) {
            int id = random.nextInt(300);
            switch (random.nextInt(6)) {
                case 0 -> map.put(id, new TestPart(randomBox(random)));
                case 1 -> map.remove(id);
                default -> {
                    TestPart part = map.get(id);
                    if (part != null) {
                        part.moveTo(randomBox(random));
                    }
                }
            }
            parts.clear();
            AABB box = randomBox(random);
            for (TestPart part : map.values()) {
                if (part.getBoundingBox().intersects(box)) {
                    parts.add(part);
                }
            }
            List<TestPart> found = find(map, box);
            assertEquals(parts.size(), found.size());
            assertEquals(new HashSet<>(parts), new HashSet<>(found));
        }
        map.clear();
        assertEquals(List.of(), find(map, new AABB(-50, 0, -50, 50, 50, 50)));
    }

    @Test
    void onlyThePartsNearbyAreLookedAt() {
        PartMap<TestPart> map = new PartMap<>();
        for (int i = 0; i < 100; i++) {
            map.put(i, new TestPart(new AABB(i * 100, 0, 0, i * 100 + 1, 1, 1)));
        }
        Collection<TestPart> near = PartMap.near(map.values(), new AABB(199, 0, 0, 202, 1, 1));
        assertEquals(1, near.size());
        assertSame(map.get(2), near.iterator().next());
    }

    @Test
    void aPartThatChangesItsLevelIsFoundInBothUntilItLeavesTheFirst() {
        PartMap<TestPart> from = new PartMap<>();
        PartMap<TestPart> to = new PartMap<>();
        AABB here = new AABB(0, 0, 0, 1, 1, 1);
        TestPart part = new TestPart(here);
        from.put(1, part);
        to.put(1, part);
        from.remove(1);
        AABB there = new AABB(500, 0, 0, 501, 1, 1);
        part.moveTo(there);
        assertEquals(List.of(), find(from, there));
        assertEquals(List.of(part), find(to, there));
        to.remove(1);
        assertEquals(List.of(), find(to, there));
        assertNull(part.place);
    }

    // On Fabric, or if another mod adds its own parts.
    @Test
    void aMapWithOtherPartsIsSearchedInWhole() {
        PartMap<Object> map = new PartMap<>();
        map.put(1, "part");
        AABB box = new AABB(0, 0, 0, 1, 1, 1);
        assertSame(map.values(), PartMap.near(map.values(), box));
        map.remove(1);
        assertEquals(List.of(), List.copyOf(PartMap.near(map.values(), box)));
    }

    @Test
    @Timeout(60)
    void aPartIsFoundWhileOthersMove() throws Exception {
        PartMap<TestPart> map = new PartMap<>();
        AABB here = new AABB(30, 0, 30, 34, 1, 34);
        TestPart still = new TestPart(here);
        map.put(0, still);
        for (int i = 1; i < 64; i++) {
            map.put(i, new TestPart(here));
        }
        AtomicBoolean done = new AtomicBoolean();
        List<Thread> movers = new ArrayList<>();
        for (int t = 0; t < 3; t++) {
            int first = 1 + t * 21;
            Random random = new Random(t);
            Thread mover = new Thread(() -> {
                while (!done.get()) {
                    map.get(first + random.nextInt(21)).moveTo(randomBox(random));
                }
            });
            mover.start();
            movers.add(mover);
        }
        try {
            for (int i = 0; i < 200_000; i++) {
                assertTrue(find(map, here).contains(still));
            }
        } finally {
            done.set(true);
            for (Thread mover : movers) {
                mover.join();
            }
        }
        for (TestPart part : map.values()) {
            assertTrue(find(map, part.box).contains(part));
        }
    }

    // Moves the target to another column after the search has visited the first one.
    private static void findOnceWhileItMoves(double from, double to) {
        PartMap<PartIndex.Part> map = new PartMap<>();
        TestPart target = new TestPart(new AABB(from, 0, 1, from + 1, 1, 2));
        AtomicBoolean moved = new AtomicBoolean();
        TestPart probe = new TestPart(new AABB(20, 0, 1, 21, 1, 2));
        PartIndex.Part mover = new PartIndex.Part() {
            private PartIndex.Place place;
            private boolean searching;

            @Override
            public AABB getBoundingBox() {
                if (this.searching && !moved.getAndSet(true)) {
                    target.moveTo(new AABB(to, 0, 1, to + 1, 1, 2));
                }
                return probe.getBoundingBox();
            }

            @Override
            public PartIndex.Place tessellate$place() {
                return this.place;
            }

            @Override
            public void tessellate$setPlace(PartIndex.Place place) {
                this.place = place;
                this.searching = true;
            }
        };
        map.put(0, target);
        map.put(1, mover);
        for (int i = 2; i < 64; i++) {
            map.put(i, new TestPart(new AABB(5_000, 0, 5_000, 5_001, 1, 5_001)));
        }

        List<PartIndex.Part> found = find(map, new AABB(18, 0, 0, 40, 1, 4));

        assertTrue(moved.get());
        assertEquals(1, found.stream().filter(part -> part == target).count(), from + " to " + to);
    }

    @Test
    void aPartThatMovesDuringTheSearchIsFoundOnce() {
        findOnceWhileItMoves(33, 20);
        findOnceWhileItMoves(20, 33);
    }
}
