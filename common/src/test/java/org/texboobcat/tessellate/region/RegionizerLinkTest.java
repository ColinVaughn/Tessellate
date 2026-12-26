package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.texboobcat.tessellate.region.RegionLink.Cells;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegionizerLinkTest {

    // Shift 0: a chunk is a cell.
    private final RegionizerSplitTest.Recorder events = new RegionizerSplitTest.Recorder();
    private final Regionizer regions = new Regionizer(0, 2, this.events);
    private final Object ship = new Object();

    private static Cells at(int x, int z) {
        return new Cells(x, z, x, z);
    }

    private void tick(int... xz) {
        for (int i = 0; i < xz.length; i += 2) {
            this.regions.queueAddChunk(xz[i], xz[i + 1]);
        }
        this.regions.update();
    }

    private void link(RegionLink... links) {
        this.regions.queueLinks(List.of(links));
        this.regions.update();
    }

    private Region at2(int x, int z) {
        return this.regions.regionForChunk(x, z);
    }

    @Test
    void aLinkMakesOneRegionOfBothPlaces() {
        tick(1000, 0, 0, 0, 500, 0);
        assertEquals(3, this.regions.regionCount());
        link(new RegionLink(this.ship, at(1000, 0), at(2, 0)));
        assertEquals(2, this.regions.regionCount());
        assertSame(at2(1000, 0), at2(0, 0));
        assertNotSame(at2(500, 0), at2(0, 0));
        assertEquals(2, at2(0, 0).sectionCount());
    }

    @Test
    void placesOutOfReachStayApart() {
        tick(1000, 0, 0, 0);
        link(new RegionLink(this.ship, at(1000, 0), at(3, 0)));
        assertEquals(2, this.regions.regionCount());
    }

    @Test
    void theRegionSplitsOnceTheShipIsGone() {
        tick(1000, 0, 0, 0);
        link(new RegionLink(this.ship, at(1000, 0), at(0, 0)));
        this.events.events.clear();
        link();
        assertEquals(2, this.regions.regionCount());
        assertEquals(1, this.events.events.stream().filter(e -> e.startsWith("split")).count());
    }

    @Test
    void theShipTakesItsRegionAlong() {
        tick(1000, 0, 0, 0, 20, 0);
        link(new RegionLink(this.ship, at(1000, 0), at(0, 0)));
        link(new RegionLink(this.ship, at(1000, 0), at(20, 0)));
        assertSame(at2(1000, 0), at2(20, 0));
        assertNotSame(at2(1000, 0), at2(0, 0));
    }

    @Test
    void aChunkThatStartsTickingNearAShipJoins() {
        tick(1000, 0);
        link(new RegionLink(this.ship, at(1000, 0), at(0, 0)));
        tick(1, 1);
        assertSame(at2(1000, 0), at2(1, 1));
    }

    @Test
    void anotherChunkStoppingDoesNotTearALinkedRegionApart() {
        tick(1000, 0, 0, 0, 1, 0);
        link(new RegionLink(this.ship, at(1000, 0), at(0, 0)));
        this.regions.queueRemoveChunk(1, 0);
        this.regions.update();
        assertEquals(1, this.regions.regionCount());
    }

    // Nothing ticks between the two, but they can collide.
    @Test
    void shipsNearEachOtherAreInOneRegion() {
        tick(1000, 0, 2000, 0);
        link(new RegionLink(this.ship, at(1000, 0), at(0, 0)),
            new RegionLink(new Object(), at(2000, 0), at(2, 0)));
        assertEquals(1, this.regions.regionCount());
    }

    @Test
    void shipsFarApartInOneRegionAreBothLinkedToIt() {
        tick(1000, 0, 2000, 0, 3000, 0, 0, 0, 2, 0, 4, 0, 6, 0, 8, 0, 10, 0);
        Object other = new Object();
        Object third = new Object();
        link(new RegionLink(this.ship, at(1000, 0), at(0, 0)),
            new RegionLink(other, at(2000, 0), at(10, 0)),
            new RegionLink(third, at(3000, 0), at(5, 0)));
        Region region = at2(0, 0);
        assertEquals(1, this.regions.regionCount());
        assertTrue(region.isLinkedTo(this.ship) && region.isLinkedTo(other)
            && region.isLinkedTo(third));
        assertEquals(Set.of(region), this.regions.linkedRegions());
    }

    // The larger region takes in the one that the link held together, in the same update.
    @Test
    void aRegionSplitsOnceTheShipIsGoneEvenIfItJoinsAnother() {
        tick(1000, 0, 0, 0, 4, 0, 5, 0, 6, 0, 7, 0);
        link(new RegionLink(this.ship, at(1000, 0), at(0, 0)));
        this.regions.queueLinks(List.of());
        tick(2, 0);
        assertSame(at2(0, 0), at2(7, 0));
        assertNotSame(at2(0, 0), at2(1000, 0));
    }

    @Test
    void theSameLinksAreNoChange() {
        tick(1000, 0, 0, 0);
        link(new RegionLink(this.ship, at(1000, 0), at(0, 0)));
        this.regions.queueLinks(List.of(new RegionLink(this.ship, at(1000, 0), at(0, 0))));
        assertFalse(this.regions.hasPendingChanges());
        this.regions.queueLinks(List.of());
        assertTrue(this.regions.hasPendingChanges());
    }

    @Test
    void everyRegionAnUpdateMayChangeIsNamedBefore() {
        tick(1000, 0, 0, 0, 20, 0, 40, 0);
        link(new RegionLink(this.ship, at(1000, 0), at(0, 0)));
        this.regions.queueLinks(List.of(new RegionLink(this.ship, at(1000, 0), at(20, 0))));
        assertEquals(Set.of(at2(0, 0), at2(20, 0)), this.regions.regionsToRelink());
        assertEquals(Set.of(at2(0, 0)), this.regions.linkedRegions());
    }

    @Test
    void aRegionKnowsWhatIsLinkedToIt() {
        tick(1000, 0, 0, 0, 20, 0);
        link(new RegionLink(this.ship, at(1000, 0), at(0, 0)));
        Region first = at2(0, 0);
        assertTrue(first.isLinkedTo(this.ship));
        assertFalse(at2(20, 0).isLinkedTo(this.ship));
        link(new RegionLink(this.ship, at(1000, 0), at(20, 0)));
        assertTrue(at2(20, 0).isLinkedTo(this.ship));
        assertFalse(at2(0, 0).isLinkedTo(this.ship));
        link();
        assertFalse(at2(20, 0).isLinkedTo(this.ship));
        assertTrue(this.regions.linkedRegions().isEmpty());
    }

    @Test
    void aHugeLinkIsNoProblem() {
        tick(1000, 0, 0, 0, -30, 70);
        link(new RegionLink(this.ship, at(1000, 0),
            Cells.ofBlocks(Double.NEGATIVE_INFINITY, -1.0e300, 1.0e300, Double.POSITIVE_INFINITY, 0)));
        assertEquals(1, this.regions.regionCount());
    }

    @Test
    void aShipOnABorderStaysPut() {
        RegionLink before = new RegionLink(this.ship, at(1000, 0), new Cells(0, 0, 1, 0));
        RegionLink inside = new RegionLink(this.ship, at(1000, 0), at(1, 0));
        assertEquals(before, before.settle(inside));
        RegionLink further = new RegionLink(this.ship, at(1000, 0), at(2, 0));
        assertEquals(further, before.settle(further));
        RegionLink muchSmaller = new RegionLink(this.ship, at(1000, 0), at(0, 0));
        assertEquals(muchSmaller, new RegionLink(this.ship, at(1000, 0), new Cells(0, 0, 5, 0))
            .settle(muchSmaller));
    }

    @Test
    void cellsOfBlocks() {
        assertEquals(new Cells(-1, 0, 0, 1), Cells.ofBlocks(-0.5, 0.0, 63.9, 64.0, 2));
    }

    // Whatever happened before, the regions are those a fresh start would give.
    @ParameterizedTest
    @ValueSource(ints = {1, 3, 8, 20})
    void changesEndUpWhereAFreshStartWould(int shipCount) {
        for (long seed = 0; seed < 10; seed++) {
            changeAtRandom(new Random(seed), shipCount, "seed " + seed);
        }
    }

    private static void changeAtRandom(Random random, int shipCount, String run) {
        Regionizer live = new Regionizer(0, 2, RegionizerListener.NOOP);
        Set<Long> ticking = new HashSet<>();
        Object[] ships = Stream.generate(Object::new).limit(shipCount).toArray();
        for (int i = 0; i < 400; i++) {
            String round = run + " round " + i;
            for (int change = 0; change < 3; change++) {
                int x = random.nextInt(24) + (random.nextInt(4) == 0 ? 1000 : 0);
                int z = random.nextInt(24);
                if (ticking.add(RegionSectionPos.pack(x, z))) {
                    live.queueAddChunk(x, z);
                } else {
                    ticking.remove(RegionSectionPos.pack(x, z));
                    live.queueRemoveChunk(x, z);
                }
            }
            List<RegionLink> links = new ArrayList<>();
            for (Object owner : ships) {
                if (random.nextInt(3) > 0) {
                    links.add(new RegionLink(owner, at(1000 + random.nextInt(24), random.nextInt(24)),
                        at(random.nextInt(24), random.nextInt(24))));
                }
            }
            live.queueLinks(links);
            live.update();

            Regionizer fresh = new Regionizer(0, 2, RegionizerListener.NOOP);
            ticking.forEach(cell -> fresh.queueAddChunk(RegionSectionPos.x(cell),
                RegionSectionPos.z(cell)));
            fresh.queueLinks(links);
            fresh.update();
            assertEquals(partition(fresh), partition(live), round);
            Set<Region> linked = new HashSet<>();
            for (Region region : live.regions()) {
                for (Object owner : ships) {
                    boolean near = links.stream().filter(link -> link.owner() == owner)
                        .flatMap(link -> reachable(link, links).stream())
                        .anyMatch(link -> region.sections().longStream()
                            .anyMatch(cell -> near(link, cell)));
                    assertEquals(near, region.isLinkedTo(owner), round);
                    if (near) {
                        linked.add(region);
                    }
                }
            }
            assertEquals(linked, live.linkedRegions(), round);
        }
    }

    // A ship and those that it can collide with, directly or through others.
    private static Set<RegionLink> reachable(RegionLink from, List<RegionLink> links) {
        Set<RegionLink> reached = new HashSet<>(Set.of(from));
        while (links.stream().anyMatch(link -> !reached.contains(link)
                && reached.stream().anyMatch(link2 -> link2.within(2, link))
                && reached.add(link))) {
        }
        return reached;
    }

    private static boolean near(RegionLink link, long cell) {
        Cells at = at(RegionSectionPos.x(cell), RegionSectionPos.z(cell));
        return link.home().within(2, at) || link.away().within(2, at);
    }

    private static Set<Set<Long>> partition(Regionizer regionizer) {
        Set<Set<Long>> all = new HashSet<>();
        regionizer.regions().forEach(region -> all.add(new HashSet<>(region.sections())));
        return all;
    }
}
