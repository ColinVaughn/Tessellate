package org.texboobcat.tessellate.mixin;

import net.minecraft.world.level.redstone.CollectingNeighborUpdater;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

// Reading the chain limit here does not depend on the parameters of the Level constructor, which
// change between versions.
@Mixin(CollectingNeighborUpdater.class)
public interface CollectingNeighborUpdaterAccessor {

    @Accessor("maxChainedNeighborUpdates")
    int tessellate$getMaxChainedNeighborUpdates();
}
