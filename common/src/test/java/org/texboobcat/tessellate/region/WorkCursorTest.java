package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.texboobcat.tessellate.Config;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkCursorTest {

    private final RegionGate gate = new RegionGate();

    @AfterEach
    void stopWorkers() {
        RegionWorkers.stop();
    }

    // Runs on a worker, where the gate can ask for a stop.
    private boolean advance(WorkCursor<Integer> cursor, Consumer<Integer> work) throws Exception {
        Config.reset();
        RegionWorkers.start();
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        assertTrue(this.gate.tryQueue(0L));
        RegionWorkers.submit(() -> {
            this.gate.tryStart();
            RegionWorkers.beginRun(this.gate);
            boolean finished = cursor.advance(work);
            RegionWorkers.endRun();
            this.gate.release();
            result.complete(finished);
        }, result::completeExceptionally);
        return result.get(5, TimeUnit.SECONDS);
    }

    @Test
    void runsEverythingWhenNobodyAsksForAStop() throws Exception {
        List<Integer> seen = new ArrayList<>();
        assertTrue(advance(new WorkCursor<>(List.of(1, 2, 3)), seen::add));
        assertEquals(List.of(1, 2, 3), seen);
    }

    @Test
    void stopsAfterTheCurrentItemAndGoesOnFromThere() throws Exception {
        WorkCursor<Integer> cursor = new WorkCursor<>(List.of(1, 2, 3, 4));
        List<Integer> seen = new ArrayList<>();
        assertFalse(advance(cursor, item -> {
            seen.add(item);
            if (item == 2) {
                this.gate.requestStop();
            }
        }));
        assertEquals(List.of(1, 2), seen);
        assertEquals(List.of(3, 4), cursor.remaining());
        assertTrue(advance(cursor, seen::add));
        assertEquals(List.of(1, 2, 3, 4), seen);
    }

    @Test
    void makesProgressEvenIfTheStopCameBeforeTheStart() throws Exception {
        WorkCursor<Integer> cursor = new WorkCursor<>(List.of(1, 2));
        List<Integer> seen = new ArrayList<>();
        advance(cursor, item -> {
            this.gate.requestStop();
            seen.add(item);
        });
        assertEquals(List.of(1), seen);
    }

    @Test
    void theRestCanBeFilteredAndAddedTo() throws Exception {
        WorkCursor<Integer> cursor = new WorkCursor<>(List.of(1, 2, 3, 4, 5));
        advance(cursor, item -> this.gate.requestStop());
        List<Integer> odd = cursor.take(item -> item % 2 == 1);
        assertEquals(List.of(3, 5), odd);
        cursor.add(List.of(9));
        assertEquals(List.of(2, 4, 9), cursor.remaining());
    }

    @Test
    void aLazyListIsBuiltOnceAndOnlyWhenNeeded() throws Exception {
        int[] built = {0};
        WorkCursor<Integer> cursor = new WorkCursor<>(() -> {
            built[0]++;
            return List.of(1, 2);
        });
        assertEquals(0, built[0]);
        advance(cursor, item -> this.gate.requestStop());
        advance(cursor, item -> { });
        assertEquals(1, built[0]);
    }

    @Test
    void theMainThreadIsNeverAskedToStop() {
        List<Integer> seen = new ArrayList<>();
        assertTrue(new WorkCursor<>(List.of(1, 2, 3)).advance(seen::add));
        assertEquals(3, seen.size());
    }
}
