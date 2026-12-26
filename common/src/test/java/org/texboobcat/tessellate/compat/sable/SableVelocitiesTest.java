package org.texboobcat.tessellate.compat.sable;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SableVelocitiesTest {

    private final SableVelocities velocities = new SableVelocities();
    private final Object pipeline = new Object();
    private final Map<Object, Vector3d> moving = new HashMap<>();
    private final Set<Object> removed = new HashSet<>();
    private final List<Object> asked = new ArrayList<>();

    @Test
    void aSubLevelHasTheVelocityOfTheLastRecord() {
        Object ship = new Object();
        assertEquals(new Vector3d(), this.linear(ship), "at rest before the first record");

        this.moving.put(ship, new Vector3d(1, 2, 3));
        this.record(ship);
        assertEquals(new Vector3d(1, 2, 3), this.linear(ship));
        assertEquals(new Vector3d(-1, -2, -3), this.angular(ship));

        this.moving.put(ship, new Vector3d(4, 5, 6));
        assertEquals(new Vector3d(1, 2, 3), this.linear(ship), "not read before the next record");
        this.record(ship);
        assertEquals(new Vector3d(4, 5, 6), this.linear(ship));
    }

    @Test
    void whatACallerDoesWithItsVectorChangesNothing() {
        Object ship = new Object();
        Object other = new Object();
        this.linear(ship).set(9, 9, 9);
        assertEquals(new Vector3d(), this.linear(other), "bodies at rest share a vector");

        this.moving.put(other, new Vector3d());
        this.moving.put(ship, new Vector3d(1, 0, 0));
        this.record(ship);
        this.linear(ship).set(9, 9, 9);
        assertEquals(new Vector3d(1, 0, 0), this.linear(ship));
    }

    @Test
    void aBodyThatIsNotASubLevelIsRecordedOnceAskedFor() {
        Object box = new Object();
        this.moving.put(box, new Vector3d(7, 0, 0));
        this.record();
        assertEquals(List.of(), this.asked);

        this.linear(box);
        this.record();
        assertEquals(new Vector3d(7, 0, 0), this.linear(box));
    }

    @Test
    void thePhysicsEngineIsNeverAskedAboutARemovedBody() {
        Object ship = new Object();
        this.moving.put(ship, new Vector3d(1, 0, 0));
        this.record(ship);
        this.asked.clear();

        this.removed.add(ship);
        this.record(ship);
        this.record();

        assertEquals(List.of(), this.asked);
        assertEquals(new Vector3d(), this.linear(ship));
    }

    @Test
    void pipelinesDoNotShareBodies() {
        Object ship = new Object();
        this.moving.put(ship, new Vector3d(1, 0, 0));
        this.record(ship);

        Vector3d into = new Vector3d(5, 5, 5);
        this.velocities.linear(new Object(), ship, into);
        assertEquals(new Vector3d(), into);
    }

    // resetVelocity takes off what it reads.
    @Test
    void aWorkerSeesItsOwnChangesUntilTheyAreRecorded() {
        Object ship = new Object();
        this.moving.put(ship, new Vector3d(1.1, 2.2, 3.3));
        this.record(ship);
        Vector3d by = this.linear(ship).negate();
        Vector3d around = this.angular(ship).negate();

        this.velocities.add(this.pipeline, ship, by, around);
        assertEquals(new Vector3d(), this.linear(ship));
        assertEquals(new Vector3d(), this.angular(ship));

        this.velocities.made(this.pipeline, ship, by, around, true);
        assertEquals(new Vector3d(), this.linear(ship), "the last record is from before");

        this.moving.put(ship, new Vector3d(0, -1, 0));
        this.record(ship);
        assertEquals(new Vector3d(0, -1, 0), this.linear(ship), "not counted twice");
    }

    @Test
    void aChangeInABatchOutlastsARecord() {
        Object ship = new Object();
        this.moving.put(ship, new Vector3d(1, 0, 0));
        this.record(ship);
        Vector3d by = new Vector3d(2, 0, 0);
        this.velocities.add(this.pipeline, ship, by, new Vector3d());

        this.record(ship);
        assertEquals(new Vector3d(3, 0, 0), this.linear(ship));

        this.velocities.made(this.pipeline, ship, by, new Vector3d(), false);
        assertEquals(new Vector3d(1, 0, 0), this.linear(ship), "it was dropped");
    }

    private Vector3d linear(Object body) {
        Vector3d into = new Vector3d(8, 8, 8);
        this.velocities.linear(this.pipeline, body, into);
        return into;
    }

    private Vector3d angular(Object body) {
        Vector3d into = new Vector3d(8, 8, 8);
        this.velocities.angular(this.pipeline, body, into);
        return into;
    }

    private void record(Object... ships) {
        this.velocities.record(this.pipeline, List.of(ships), this.removed::contains,
            (body, into) -> {
                this.asked.add(body);
                into.set(this.moving.get(body));
            },
            (body, into) -> into.set(this.moving.get(body)).negate());
    }
}
