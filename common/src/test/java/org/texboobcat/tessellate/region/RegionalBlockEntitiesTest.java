package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RegionalBlockEntitiesTest {

    private record Ticker(BlockPos getPos) implements TickingBlockEntity {
        @Override
        public void tick() {
        }

        @Override
        public boolean isRemoved() {
            return false;
        }

        @Override
        public String getType() {
            return "test";
        }
    }

    @Test
    void addingLeavesTheListOfARunningPassAlone() {
        Regionizer regions = new Regionizer(0, 2, RegionizerListener.NOOP);
        regions.queueAddChunk(0, 0);
        regions.update();
        Region region = regions.regionForChunk(0, 0);
        RegionalBlockEntities blockEntities = new RegionalBlockEntities("test", regions,
            new Int2ObjectOpenHashMap<>(), new RegionTickState(-1));
        TickingBlockEntity old = new Ticker(new BlockPos(1, 0, 1));
        TickingBlockEntity made = new Ticker(new BlockPos(2, 0, 1));

        Int2ObjectMap<List<TickingBlockEntity>> grouped =
            blockEntities.snapshot(new ArrayList<>(List.of(old)));
        List<TickingBlockEntity> running = blockEntities.dueIn(LevelRegionIndex.runFor(region),
            grouped.get(region.id()));
        blockEntities.add(List.of(made), grouped);

        assertEquals(List.of(old), running);
        assertEquals(List.of(old, made), grouped.get(region.id()));
    }
}
