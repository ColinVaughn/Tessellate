package org.texboobcat.tessellate.region;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegionalTaskQueueTest {

    @Test
    void dispatchesOnlyToTheCurrentOwner() {
        RegionalTaskQueue queue = new RegionalTaskQueue();
        Region first = new Region(1, 2);
        Region second = new Region(2, 2);
        BlockPos firstPos = new BlockPos(0, 64, 0);
        BlockPos secondPos = new BlockPos(64, 64, 0);
        BlockPos unownedPos = new BlockPos(128, 64, 0);
        List<String> ran = new ArrayList<>();

        queue.add(firstPos, () -> ran.add("first"));
        queue.add(secondPos, () -> ran.add("second"));
        queue.add(unownedPos, () -> ran.add("unowned"));

        java.util.function.Function<BlockPos, Region> ownerAt = pos ->
            pos.equals(firstPos) ? first : pos.equals(secondPos) ? second : null;
        queue.drain(first, ownerAt);
        assertEquals(List.of("first"), ran);
        queue.drain(null, ownerAt);
        assertEquals(List.of("first", "unowned"), ran);
        queue.drain(second, ownerAt);
        assertEquals(List.of("first", "unowned", "second"), ran);
    }

    @Test
    void overlappingDrainsKeepEachOwnersOrder() {
        RegionalTaskQueue queue = new RegionalTaskQueue();
        Region first = new Region(1, 2);
        Region second = new Region(2, 2);
        BlockPos firstPos = new BlockPos(0, 64, 0);
        BlockPos secondPos = new BlockPos(64, 64, 0);
        java.util.function.Function<BlockPos, Region> ownerAt = pos ->
            pos.equals(firstPos) ? first : second;
        List<String> ran = new ArrayList<>();

        // The second region drains while the first is mid-drain, as concurrent workers do.
        queue.add(secondPos, () -> ran.add("second-1"));
        queue.add(firstPos, () -> {
            ran.add("first");
            queue.drain(second, ownerAt);
        });
        queue.add(secondPos, () -> ran.add("second-2"));
        queue.drain(first, ownerAt);

        assertEquals(List.of("first", "second-1", "second-2"), ran);
        assertTrue(queue.isEmpty());
    }

    @Test
    void workQueuedDuringADrainWaitsForTheNextDrain() {
        RegionalTaskQueue queue = new RegionalTaskQueue();
        Region region = new Region(1, 2);
        BlockPos pos = new BlockPos(0, 64, 0);
        java.util.function.Function<BlockPos, Region> ownerAt = ignored -> region;
        int[] runs = {0};
        Runnable[] requeue = new Runnable[1];
        requeue[0] = () -> {
            runs[0]++;
            queue.add(pos, requeue[0]);
        };

        queue.add(pos, requeue[0]);
        queue.drain(region, ownerAt);
        assertEquals(1, runs[0]);
        queue.drain(region, ownerAt);
        assertEquals(2, runs[0]);
    }
}
