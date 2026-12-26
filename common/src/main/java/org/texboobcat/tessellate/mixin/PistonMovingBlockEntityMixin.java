package org.texboobcat.tessellate.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;

// A block moved by a piston just outside a running region goes on moving, so the piston's timing
// holds. It does not push entities meanwhile: the search for them would wait for the region.
@Mixin(PistonMovingBlockEntity.class)
public abstract class PistonMovingBlockEntityMixin {

    @Inject(method = {"moveCollidedEntities", "moveStuckEntities"}, at = @At("HEAD"),
        cancellable = true)
    private static void tessellate$skipBesideRunningRegion(Level level, BlockPos pos, float progress,
                                                          PistonMovingBlockEntity piston,
                                                          CallbackInfo ci) {
        if (!Config.asyncRegionLoops || RegionWorkers.isWorkerThread()
            || !(level instanceof ServerLevel serverLevel)) {
            return;
        }
        LevelRegionIndex index = RegionTracker.index(serverLevel);
        if (index != null && index.unownedTickersWait(pos)) {
            ci.cancel();
        }
    }
}
