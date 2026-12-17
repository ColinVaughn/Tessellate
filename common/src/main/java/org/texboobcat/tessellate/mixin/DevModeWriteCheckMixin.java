package org.texboobcat.tessellate.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.guard.CrossRegionWrites;
import org.texboobcat.tessellate.region.RegionWorkers;

// See CrossRegionWrites.
@Mixin(Level.class)
public abstract class DevModeWriteCheckMixin {

    @Inject(
        method = "setBlock(Lnet/minecraft/core/BlockPos;"
            + "Lnet/minecraft/world/level/block/state/BlockState;II)Z",
        at = @At("HEAD"))
    private void tessellate$checkCrossRegionWrite(BlockPos pos, BlockState state, int flags,
                                                int recursionLeft,
                                                CallbackInfoReturnable<Boolean> cir) {
        if (Config.devMode && RegionWorkers.isWorkerThread()
            && (Object) this instanceof ServerLevel level) {
            CrossRegionWrites.check(level, pos);
        }
    }
}
