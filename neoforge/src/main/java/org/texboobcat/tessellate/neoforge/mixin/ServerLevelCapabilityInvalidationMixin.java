package org.texboobcat.tessellate.neoforge.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.RegionWorkers;

// Invalidation runs the listeners of the BlockCapabilityCaches watching the position, which
// disable the cache while their mod callback runs. Their owners are the block entities next to
// it, so a region still ticking there could call getCapability() in that window and throw. Block
// writes already lease the target region; mods also invalidate directly from main-thread events
// that run beside async regions, so those wait the same way.
@Mixin(ServerLevel.class)
public abstract class ServerLevelCapabilityInvalidationMixin {

    @Inject(method = "invalidateCapabilities(Lnet/minecraft/core/BlockPos;)V", at = @At("HEAD"))
    private void tessellate$leaseInvalidatedPos(BlockPos pos, CallbackInfo ci) {
        if (Config.asyncRegionLoops && !RegionWorkers.isWorkerThread()) {
            ((LevelRegionIndex.RegionalLevelAccess) this).tessellate$leasePos(pos);
        }
    }

    @Inject(method = "invalidateCapabilities(Lnet/minecraft/world/level/ChunkPos;)V",
        at = @At("HEAD"))
    private void tessellate$leaseInvalidatedChunk(ChunkPos pos, CallbackInfo ci) {
        if (Config.asyncRegionLoops && !RegionWorkers.isWorkerThread()) {
            ((LevelRegionIndex.RegionalLevelAccess) this).tessellate$leasePos(pos.getWorldPosition());
        }
    }
}
