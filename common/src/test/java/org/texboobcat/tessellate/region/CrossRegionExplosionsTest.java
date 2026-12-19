package org.texboobcat.tessellate.region;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class CrossRegionExplosionsTest {

    // Chunk x 1 belongs to another region; every other chunk to this one or to none.
    private static final long FOREIGN = ChunkPos.asLong(1, 0);

    @Test
    void anExplosionInsideItsRegionIsLeftAlone() {
        List<BlockPos> toBlow = List.of(new BlockPos(0, 64, 0), new BlockPos(15, 64, 15),
            new BlockPos(-1, 64, 0));

        assertNull(CrossRegionExplosions.split(toBlow, chunk -> chunk == FOREIGN));
    }

    @Test
    void blocksAreSplitByOwnerKeepingTheirOrder() {
        BlockPos a = new BlockPos(0, 64, 0);
        BlockPos b = new BlockPos(16, 64, 0);
        BlockPos c = new BlockPos(1, 65, 0);
        BlockPos d = new BlockPos(31, 63, 15);
        BlockPos e = new BlockPos(-5, 64, 3);

        CrossRegionExplosions.Split split =
            CrossRegionExplosions.split(List.of(a, b, c, d, e), chunk -> chunk == FOREIGN);

        assertEquals(List.of(a, c, e), split.here());
        assertEquals(List.of(b, d), split.elsewhere());
    }

    @Test
    void ownersAreAskedOncePerRunOfBlocksInOneChunk() {
        List<BlockPos> toBlow = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            toBlow.add(new BlockPos(i % 16, 64 + i, 0));
        }
        for (int i = 0; i < 50; i++) {
            toBlow.add(new BlockPos(16 + i % 16, 64, 0));
        }
        List<Long> asked = new ArrayList<>();

        CrossRegionExplosions.Split split = CrossRegionExplosions.split(toBlow, chunk -> {
            asked.add(chunk);
            return chunk == FOREIGN;
        });

        assertEquals(List.of(ChunkPos.asLong(0, 0), FOREIGN), asked);
        assertEquals(50, split.here().size());
        assertEquals(50, split.elsewhere().size());
    }

    @Test
    void anExplosionEntirelyInAnotherRegionBreaksNothingHere() {
        List<BlockPos> toBlow = List.of(new BlockPos(16, 64, 0), new BlockPos(17, 64, 0));

        CrossRegionExplosions.Split split =
            CrossRegionExplosions.split(toBlow, chunk -> chunk == FOREIGN);

        assertEquals(List.of(), split.here());
        assertEquals(toBlow, split.elsewhere());
    }
}
