package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.texboobcat.tessellate.guard.RegionThreadContext;
import org.texboobcat.tessellate.region.RegionLink.Cells;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(60)
class RegionLinksTest {

    private final Object ship = new Object();

    @AfterEach
    void clear() {
        RegionLinks.clear();
        RegionWorkers.stop();
    }

    @Test
    void onlyAWorkerWhoseRegionIsNotLinkedIsOutOfReach() {
        Region linked = new Region(1, 2);
        linked.linkTo(Set.of(this.ship));
        Region other = new Region(2, 2);

        assertTrue(inReach(other), "nothing links regions, so nothing is known to be far");
        RegionLinks.register((level, shift, links) -> { });
        assertTrue(inReach(linked));
        assertFalse(inReach(other));
        assertTrue(inReach(null), "a worker task that ticks no region");
        assertNull(RegionLinks.limit(), "the main thread");
    }

    @Test
    void aLinkThatHasHardlyMovedKeepsItsCells() {
        Cells home = new Cells(100, 100, 100, 100);
        AtomicReference<Cells> away = new AtomicReference<>(new Cells(0, 0, 1, 0));
        RegionLinks.register((level, shift, links) ->
            links.accept(new RegionLink(this.ship, home, away.get())));

        List<RegionLink> first = RegionLinks.collect(null, 2, List.of());
        away.set(new Cells(0, 0, 0, 0));
        List<RegionLink> still = RegionLinks.collect(null, 2, first);
        away.set(new Cells(5, 0, 5, 0));
        List<RegionLink> moved = RegionLinks.collect(null, 2, still);

        assertEquals(first, still);
        assertEquals(new Cells(5, 0, 5, 0), moved.get(0).away());
    }

    private boolean inReach(Region region) {
        AtomicReference<Boolean> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        RegionWorkers.start();
        RegionWorkers.submit(() -> {
            if (region != null) {
                RegionThreadContext.enter(region, "test");
            }
            try {
                Region limit = RegionLinks.limit();
                result.set(limit == null || limit.isLinkedTo(this.ship));
            } finally {
                if (region != null) {
                    RegionThreadContext.exit();
                }
            }
        }, failure::set);
        RegionWorkers.awaitIdle();
        assertEquals(null, failure.get());
        return result.get();
    }
}
