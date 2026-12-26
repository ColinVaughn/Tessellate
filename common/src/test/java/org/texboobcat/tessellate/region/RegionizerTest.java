package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegionizerTest {

    static final class Recorder implements RegionizerListener {
        final List<String> events = new ArrayList<>();

        @Override
        public void onRegionCreated(Region region) {
            events.add("created:" + region.id());
        }

        @Override
        public void onRegionsMerged(Region survivor, List<Region> merged) {
            List<Integer> ids = new ArrayList<>();
            merged.forEach(r -> ids.add(r.id()));
            ids.sort(null);
            events.add("merged:" + survivor.id() + "<-" + ids);
        }

        @Override
        public void onRegionSplit(Region original, List<Region> splitOff) {
            List<Integer> ids = new ArrayList<>();
            splitOff.forEach(r -> ids.add(r.id()));
            ids.sort(null);
            events.add("split:" + original.id() + "->" + ids);
        }

        @Override
        public void onRegionDestroyed(Region region) {
            events.add("destroyed:" + region.id());
        }
    }

    private static Regionizer regionizer(Recorder recorder) {
        // sectionShift 2 (4x4 chunk sections), mergeRadius 2
        return new Regionizer(2, 2, recorder);
    }

    @Test
    void pendingChangesDoNotApplyUntilUpdate() {
        Recorder rec = new Recorder();
        Regionizer r = regionizer(rec);
        r.queueAddChunk(0, 0);
        assertEquals(0, r.regionCount());
        assertTrue(rec.events.isEmpty());
        r.update();
        assertEquals(1, r.regionCount());
    }

    @Test
    void firstChunkCreatesOneRegion() {
        Recorder rec = new Recorder();
        Regionizer r = regionizer(rec);
        r.queueAddChunk(0, 0);
        r.update();
        assertEquals(1, r.regionCount());
        assertEquals(List.of("created:1"), rec.events);
        assertNotNull(r.regionForChunk(0, 0));
    }

    @Test
    void chunksInTheSameSectionShareARegion() {
        Regionizer r = regionizer(new Recorder());
        r.queueAddChunk(0, 0);
        r.queueAddChunk(3, 3); // same 4x4 section
        r.update();
        assertEquals(1, r.regionCount());
        assertSame(r.regionForChunk(0, 0), r.regionForChunk(3, 3));
    }

    @Test
    void farApartChunksMakeSeparateRegions() {
        Regionizer r = regionizer(new Recorder());
        r.queueAddChunk(0, 0);
        r.queueAddChunk(64, 0); // section 16, well beyond mergeRadius 2
        r.update();
        assertEquals(2, r.regionCount());
        assertNotSame(r.regionForChunk(0, 0), r.regionForChunk(64, 0));
    }

    @Test
    void sectionsWithinMergeRadiusJoinTheSameRegion() {
        Regionizer r = regionizer(new Recorder());
        r.queueAddChunk(0, 0);   // section 0,0
        r.queueAddChunk(8, 0);   // section 2,0 -> chebyshev 2 == mergeRadius
        r.update();
        assertEquals(1, r.regionCount());
        assertSame(r.regionForChunk(0, 0), r.regionForChunk(8, 0));
    }

    @Test
    void sectionsJustBeyondMergeRadiusStaySeparate() {
        Regionizer r = regionizer(new Recorder());
        r.queueAddChunk(0, 0);    // section 0,0
        r.queueAddChunk(12, 0);   // section 3,0 -> chebyshev 3 > mergeRadius 2
        r.update();
        assertEquals(2, r.regionCount());
    }

    @Test
    void bridgingSectionMergesTwoRegions() {
        Recorder rec = new Recorder();
        Regionizer r = regionizer(rec);
        r.queueAddChunk(0, 0);    // section 0,0
        r.queueAddChunk(24, 0);   // section 6,0
        r.update();
        assertEquals(2, r.regionCount());

        rec.events.clear();
        r.queueAddChunk(12, 0);   // section 3,0 -> chebyshev 3 from both section 0 and section 6
        r.update();
        assertEquals(3, r.regionCount(), "section 3 reaches neither neighbor, so it stands alone");

        r.queueAddChunk(4, 0);    // section 1,0 -> radius 1 from section 0, radius 2 from section 3
        r.update();
        assertEquals(2, r.regionCount(), "sections 0-1-3 join; section 6 is still isolated");

        r.queueAddChunk(16, 0);   // section 4,0 -> radius 1 from section 3, radius 2 from section 6
        r.update();
        assertEquals(1, r.regionCount(), "sections 0-1-3-4-6 now form one chain");
    }

    @Test
    void mergeKeepsTheLargestRegionAsSurvivor() {
        Recorder rec = new Recorder();
        Regionizer r = regionizer(rec);
        // Region A: sections 0,0 / 1,0 / 2,0 (three sections)
        r.queueAddChunk(0, 0);
        r.queueAddChunk(4, 0);
        r.queueAddChunk(8, 0);
        // Region B: section 8,0 (one section, far away)
        r.queueAddChunk(32, 0);
        r.update();
        assertEquals(2, r.regionCount());
        Region big = r.regionForChunk(0, 0);
        Region small = r.regionForChunk(32, 0);
        assertEquals(3, big.sectionCount());
        assertEquals(1, small.sectionCount());

        rec.events.clear();
        // sections 4,0 and 6,0 bridge them
        r.queueAddChunk(16, 0);
        r.queueAddChunk(24, 0);
        r.update();

        assertEquals(1, r.regionCount());
        Region survivor = r.regionForChunk(0, 0);
        assertSame(big, survivor, "the larger region should absorb the smaller");
        assertSame(survivor, r.regionForChunk(32, 0));
        assertTrue(rec.events.stream().anyMatch(e -> e.startsWith("merged:")));
        assertTrue(rec.events.contains("destroyed:" + small.id()));
    }

    @Test
    void otherThreadsSeeTopologyPublishedByUpdate() throws Exception {
        Regionizer r = regionizer(new Recorder());
        r.queueAddChunk(0, 0);
        r.update();
        Region first = r.regionForChunk(0, 0);
        assertNotNull(first);

        Region[] seen = new Region[1];
        Thread reader = new Thread(() -> seen[0] = r.regionForChunk(0, 0));
        reader.start();
        reader.join();
        assertSame(first, seen[0]);
    }

    @Test
    void listenerCallbacksSeeTheTopologyBeingApplied() {
        List<Boolean> splitOffOwnTheirSections = new ArrayList<>();
        Regionizer[] holder = new Regionizer[1];
        RegionizerListener listener = new RegionizerListener() {
            @Override
            public void onRegionSplit(Region original, List<Region> splitOff) {
                for (Region fresh : splitOff) {
                    for (long section : fresh.sections()) {
                        splitOffOwnTheirSections.add(holder[0].regionForSection(section) == fresh);
                    }
                }
            }
        };
        Regionizer r = new Regionizer(2, 2, listener);
        holder[0] = r;
        r.queueAddChunk(0, 0);   // section 0,0
        r.queueAddChunk(8, 0);   // section 2,0 bridges the gap
        r.queueAddChunk(16, 0);  // section 4,0
        r.update();
        assertEquals(1, r.regionCount());

        r.queueRemoveChunk(8, 0);
        r.update();
        assertEquals(2, r.regionCount());
        assertTrue(!splitOffOwnTheirSections.isEmpty());
        assertTrue(splitOffOwnTheirSections.stream().allMatch(Boolean::booleanValue));
    }

    private static Regionizer splittingRegionizer(RegionizerListener listener) {
        // mergeRadius 1 keeps the geometry easy to reason about
        return new Regionizer(2, 1, listener);
    }

    @Test
    void sectionStaysWhileAnyOfItsChunksTick() {
        Regionizer r = splittingRegionizer(RegionizerListener.NOOP);
        r.queueAddChunk(0, 0);
        r.queueAddChunk(1, 0); // same section
        r.update();
        assertEquals(1, r.regionCount());

        r.queueRemoveChunk(0, 0);
        r.update();
        assertEquals(1, r.regionCount(), "section still has a ticking chunk");

        r.queueRemoveChunk(1, 0);
        r.update();
        assertEquals(0, r.regionCount(), "last chunk gone, region destroyed");
    }

    @Test
    void removingTheOnlySectionDestroysTheRegion() {
        Recorder rec = new Recorder();
        Regionizer r = splittingRegionizer(rec);
        r.queueAddChunk(0, 0);
        r.update();
        int id = r.regionForChunk(0, 0).id();

        rec.events.clear();
        r.queueRemoveChunk(0, 0);
        r.update();

        assertEquals(0, r.regionCount());
        assertEquals(List.of("destroyed:" + id), rec.events);
        assertNull(r.regionForChunk(0, 0));
    }

    @Test
    void removingAMiddleSectionSplitsTheRegion() {
        Recorder rec = new Recorder();
        Regionizer r = splittingRegionizer(rec);
        // A line of three sections: 0,0 - 1,0 - 2,0 (chunks 0, 4, 8 at shift 2)
        r.queueAddChunk(0, 0);
        r.queueAddChunk(4, 0);
        r.queueAddChunk(8, 0);
        r.update();
        assertEquals(1, r.regionCount());

        rec.events.clear();
        r.queueRemoveChunk(4, 0); // remove the middle
        r.update();

        assertEquals(2, r.regionCount());
        assertNotSame(r.regionForChunk(0, 0), r.regionForChunk(8, 0));
        assertNull(r.regionForChunk(4, 0));
        assertEquals(1, r.splitCount());
        assertTrue(rec.events.stream().anyMatch(e -> e.startsWith("split:")));
        assertTrue(rec.events.stream().anyMatch(e -> e.startsWith("created:")));
    }

    @Test
    void removingAnEdgeSectionDoesNotSplit() {
        Regionizer r = splittingRegionizer(RegionizerListener.NOOP);
        r.queueAddChunk(0, 0);
        r.queueAddChunk(4, 0);
        r.queueAddChunk(8, 0);
        r.update();

        r.queueRemoveChunk(8, 0);
        r.update();

        assertEquals(1, r.regionCount());
        assertEquals(0, r.splitCount());
    }

    @Test
    void splitKeepsTheLargestComponentInTheOriginalRegion() {
        Regionizer r = splittingRegionizer(RegionizerListener.NOOP);
        // sections 0..4 on a line; removing section 1 leaves {0} and {2,3,4}
        for (int i = 0; i <= 4; i++) {
            r.queueAddChunk(i * 4, 0);
        }
        r.update();
        Region original = r.regionForChunk(0, 0);
        int originalId = original.id();

        r.queueRemoveChunk(4, 0); // section 1
        r.update();

        assertEquals(2, r.regionCount());
        Region big = r.regionForChunk(8, 0);
        Region small = r.regionForChunk(0, 0);
        assertEquals(3, big.sectionCount());
        assertEquals(1, small.sectionCount());
        assertEquals(originalId, big.id(), "the larger component keeps the original id");
    }

    @Test
    void splitIntoThreeComponents() {
        Regionizer r = splittingRegionizer(RegionizerListener.NOOP);
        // sections 0,1,2,3,4 -> remove 1 and 3 -> {0} {2} {4}
        for (int i = 0; i <= 4; i++) {
            r.queueAddChunk(i * 4, 0);
        }
        r.update();

        r.queueRemoveChunk(4, 0);
        r.queueRemoveChunk(12, 0);
        r.update();

        assertEquals(3, r.regionCount());
        assertNotSame(r.regionForChunk(0, 0), r.regionForChunk(8, 0));
        assertNotSame(r.regionForChunk(8, 0), r.regionForChunk(16, 0));
    }

    @Test
    void addAndRemoveInTheSameBatchCancelOut() {
        Regionizer r = splittingRegionizer(RegionizerListener.NOOP);
        r.queueAddChunk(0, 0);
        r.queueRemoveChunk(0, 0);
        r.update();
        assertEquals(0, r.regionCount());
        assertFalse(r.hasPendingChanges());
    }

    @Test
    void everySectionMapsToARegionAfterChurn() {
        Regionizer r = splittingRegionizer(RegionizerListener.NOOP);
        for (int x = 0; x < 12; x++) {
            for (int z = 0; z < 12; z++) {
                r.queueAddChunk(x, z);
            }
        }
        r.update();
        assertEquals(1, r.regionCount());
        assertEquals(9, assertSectionsMapBack(r));

        for (int x = 4; x < 8; x++) {
            for (int z = 0; z < 12; z++) {
                r.queueRemoveChunk(x, z);
            }
        }
        r.update();

        assertEquals(2, r.regionCount());
        assertEquals(6, assertSectionsMapBack(r));
    }

    // Returns how many sections there are.
    private static int assertSectionsMapBack(Regionizer r) {
        int counted = 0;
        for (Region region : r.regions()) {
            counted += region.sectionCount();
            for (long section : region.sections()) {
                assertSame(region, r.regionForSection(section),
                    "section " + RegionSectionPos.toString(section) + " maps to the wrong region");
            }
        }
        return counted;
    }
}
