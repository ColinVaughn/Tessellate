package org.texboobcat.tessellate.mixin.accessor;

import net.minecraft.world.ticks.LevelChunkTicks;
import net.minecraft.world.ticks.SavedTick;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

@Mixin(LevelChunkTicks.class)
public interface LevelChunkTicksAccessor<T> {

    // The ticks a chunk was loaded with, until it begins to tick. Null from then on.
    @Accessor("pendingTicks")
    List<SavedTick<T>> tessellate$pendingTicks();

    @Accessor("pendingTicks")
    void tessellate$setPendingTicks(List<SavedTick<T>> ticks);
}
