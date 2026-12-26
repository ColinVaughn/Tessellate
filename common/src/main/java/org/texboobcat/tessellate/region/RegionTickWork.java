package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntPredicate;

// What the regions of a level have to do in one server tick, captured from the vanilla level tick.
record RegionTickWork(long gameTime, List<ScheduledDrain> drains,
                      LevelRegionIndex.RegionalChunkWork chunks,
                      @Nullable BooleanSupplier blockEvents,
                      Int2ObjectMap<List<TickingBlockEntity>> tickers,
                      Consumer<Entity> entityTick, boolean entityPhase,
                      LevelRegionIndex.RegionalLevelAccess level) {

    // The body returns true once no tick is left that was due.
    record ScheduledDrain(IntPredicate body, int fullBudget) {
    }

    List<TickingBlockEntity> tickersOf(int regionId) {
        List<TickingBlockEntity> own = this.tickers.get(regionId);
        return own == null ? List.of() : own;
    }

    List<BooleanSupplier> blockSteps(LevelRegionIndex.RegionRun run) {
        List<BooleanSupplier> steps = new ArrayList<>(this.drains.size() + 2);
        for (ScheduledDrain drain : this.drains) {
            int budget = Math.max(1, (int) (drain.fullBudget() * run.share()));
            steps.add(() -> drain.body().test(budget));
        }
        steps.add(this.chunks.tickRegion().apply(run));
        if (this.blockEvents != null) {
            steps.add(this.blockEvents);
        }
        return steps;
    }
}
