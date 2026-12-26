package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.region.RegionWorkers;

// The constructor looks for a random place to stand near the world spawn, and loads the chunks
// there. On a worker it can only be a mod's fake player, which the mod puts where it needs it.
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerSpawnMixin {

    @WrapMethod(method = "adjustSpawnLocation")
    private BlockPos tessellate$stayAtSpawn(ServerLevel level, BlockPos spawn,
                                            Operation<BlockPos> original) {
        return RegionWorkers.isWorkerThread() ? spawn : original.call(level, spawn);
    }
}
