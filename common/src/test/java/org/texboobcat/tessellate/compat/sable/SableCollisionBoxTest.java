package org.texboobcat.tessellate.compat.sable;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import org.texboobcat.tessellate.region.Region;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SableCollisionBoxTest {

    // Sable stops at the first block it collides with most, so the order matters too.
    @Test
    void theBlocksInTheBoundsComeInTheSameOrder() {
        Random random = new Random(1);
        for (int round = 0; round < 2000; round++) {
            BlockPos min = corner(random);
            BlockPos max = min.offset(random.nextInt(6), random.nextInt(6), random.nextInt(6));
            BlockPos from = corner(random);
            BlockPos to = from.offset(random.nextInt(6), random.nextInt(6), random.nextInt(6));
            List<BlockPos> expected = new ArrayList<>();
            for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
                if (pos.getX() >= from.getX() && pos.getX() <= to.getX()
                    && pos.getY() >= from.getY() && pos.getY() <= to.getY()
                    && pos.getZ() >= from.getZ() && pos.getZ() <= to.getZ()) {
                    expected.add(pos.immutable());
                }
            }

            SableCollisionBox.Bounds bounds = new SableCollisionBox.Bounds(from.getX(),
                from.getY(), from.getZ(), to.getX(), to.getY(), to.getZ());
            assertEquals(expected, blocks(bounds.within(min, max)));
            // A box given by its corners cannot be empty.
            assertEquals(expected.isEmpty() ? List.of(min) : expected, blocks(
                BlockPos.betweenClosed(bounds.lowest(min, max), bounds.highest(min, max))));
        }
    }

    // Sable's bounds of a sub-level without blocks are inside out.
    @Test
    void aSubLevelWithoutBlocksHasNone() {
        SableCollisionBox.Bounds none = new SableCollisionBox.Bounds(Integer.MAX_VALUE,
            Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE,
            Integer.MIN_VALUE);

        assertTrue(none.isEmpty());
        assertFalse(none.within(BlockPos.ZERO, new BlockPos(9, 9, 9)).iterator().hasNext());
    }

    // The sub-level's own region may be changing them.
    @Test
    void anotherRegionUsesTheBoundsFromTheStartOfTheTick() {
        Object subLevel = new Object();
        SableCollisionBox.Bounds before = new SableCollisionBox.Bounds(0, 0, 0, 1, 1, 1);
        SableCollisionBox.Bounds now = new SableCollisionBox.Bounds(0, 0, 0, 2, 2, 2);
        Region other = new Region(1, 2);

        assertNull(SableCollisionBox.boundsFor(other, subLevel, ship -> now), "not known yet");
        SableCollisionBox.record(subLevel, before);
        assertEquals(before, SableCollisionBox.boundsFor(other, subLevel, ship -> now));
        assertEquals(now, SableCollisionBox.boundsFor(null, subLevel, ship -> now));

        SableCollisionBox.record(subLevel, new SableCollisionBox.Bounds(1, 1, 1, 0, 0, 0));
        assertNull(SableCollisionBox.boundsFor(other, subLevel, ship -> now), "had no blocks");
    }

    @Test
    void onlyBoxesFarLargerThanAnEntityAreLimited() {
        assertTrue(SableCollisionBox.isSmall(BlockPos.ZERO, new BlockPos(5, 6, 5)));
        assertFalse(SableCollisionBox.isSmall(BlockPos.ZERO, new BlockPos(3000, 6, 5)));
        assertFalse(SableCollisionBox.isSmall(new BlockPos(-20_000_000, -64, -20_000_000),
            new BlockPos(20_000_000, 319, 20_000_000)), "too many to count in an int");
    }

    private static List<BlockPos> blocks(Iterable<BlockPos> box) {
        List<BlockPos> blocks = new ArrayList<>();
        box.forEach(pos -> blocks.add(pos.immutable()));
        return blocks;
    }

    private static BlockPos corner(Random random) {
        return new BlockPos(random.nextInt(8) - 4, random.nextInt(8) - 4, random.nextInt(8) - 4);
    }
}
