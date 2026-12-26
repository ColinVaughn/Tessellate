package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CarriedEntitiesTest {

    private final CarriedEntities.Progress progress = new CarriedEntities.Progress();

    private String next(int now) {
        this.progress.next(now);
        int last = this.progress.adjustFrom();
        return last == 0 ? "" : last + "-" + now
            + (this.progress.adjustTeleported() ? " teleported" : "");
    }

    private void walks() {
        this.progress.ticks(true);
        this.progress.travelled();
    }

    @Test
    void onlyAnEntityThatWasMovedAlongIsAdjusted() {
        assertEquals("", next(3), "it is new");
        walks();
        assertEquals("", next(4));
        walks();
        assertEquals("4-7", next(7));
        walks();
        assertEquals("7-7", next(7));
        this.progress.ticks(true);
        assertEquals("", next(9), "it swam");
        this.progress.ticks(false);
        assertEquals("9-9", next(9), "an item never travels");
    }

    @Test
    void anEntityWhoseTicksAreCancelledStaysBehind() {
        next(3);
        walks();
        next(4);
        assertEquals("", next(4), "the first tick did not move it");
        assertEquals("", next(6), "a fast region would not have moved it either");
        walks();
        assertEquals("6-8", next(8));
    }

    @Test
    void aTeleportedEntityMissesOnlyWhatComesAfter() {
        this.progress.teleport(2);
        assertEquals("", next(3), "it had not ticked yet");
        walks();
        this.progress.teleport(5);
        assertEquals("5-8 teleported", next(8));
        walks();
        this.progress.teleport(8);
        assertEquals("8-10 teleported", next(10), "it ticked before the teleport");
        walks();
        assertEquals("10-12", next(12));
    }

    @Test
    void anEntityThatIsMovedRelativeToItselfStillMissesWhatItMissed() {
        next(3);
        walks();
        CarriedEntities.Progress since = this.progress.copy();
        this.progress.teleport(7);
        this.progress.teleportRelative(since, true);
        assertEquals("3-9 teleported", next(9));
        walks();
        this.progress.teleportRelative(this.progress.copy(), false);
        assertEquals("9-12", next(12), "it only turned");
    }

    @Test
    void aTeleportByAnEventRightBeforeItsTickCounts() {
        next(3);
        walks();
        assertEquals("3-8", next(8));
        CarriedEntities.Progress since = this.progress.copy();
        this.progress.teleport(8);
        assertEquals(0, this.progress.adjustFrom());
        this.progress.teleportRelative(since, true);
        assertEquals(3, this.progress.adjustFrom());
        assertTrue(this.progress.adjustTeleported());
    }

    @Test
    void aTeleportBeforeItsOwnTickLeavesItThatMovement() {
        next(3);
        walks();
        // Such as from a repeating command block.
        this.progress.teleport(4);
        assertEquals("", next(4));
        walks();
        this.progress.teleport(9);
        assertEquals("", next(9), "what it missed before is in the past");
        walks();
        this.progress.teleport(12);
        assertEquals("12-14 teleported", next(14), "a slow region did not tick it in 12");
        walks();
        this.progress.teleport(15);
        this.progress.teleport(17);
        assertEquals("17-20 teleported", next(20), "only the last one counts");
    }

    @Test
    void onlyAnEntityThatMissedATickOrTicksAgainIsAdjusted() {
        assertFalse(CarriedEntities.needsAdjusting(4, 5), "once in each tick");
        assertTrue(CarriedEntities.needsAdjusting(3, 5));
        assertTrue(CarriedEntities.needsAdjusting(5, 5));
        assertFalse(CarriedEntities.needsAdjusting(0, 5), "it is new");
        assertFalse(CarriedEntities.needsAdjusting(9, 5), "it comes from another level");
    }
}
