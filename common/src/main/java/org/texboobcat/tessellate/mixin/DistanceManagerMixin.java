package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.TickingTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.TickingLevels;
import org.texboobcat.tessellate.region.MainThreadCalls;

// See TickingLevels.
@Mixin(DistanceManager.class)
public abstract class DistanceManagerMixin {

    @WrapMethod(method = "runAllUpdates")
    private boolean tessellate$holdMainThreadCalls(ChunkMap chunkMap, Operation<Boolean> original) {
        boolean held = MainThreadCalls.hold();
        try {
            return original.call(chunkMap);
        } finally {
            MainThreadCalls.release(held);
        }
    }

    // Skips the original, and so other mods' changes to it: calling it would box on a hot path.
    @WrapOperation(method = {"inEntityTickingRange", "inBlockTickingRange"}, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/level/TickingTracker;getLevel(J)I"))
    private int tessellate$tickingLevel(TickingTracker tracker, long chunkPos,
                                        Operation<Integer> original) {
        return ((TickingLevels) tracker).tessellate$tickingLevel(chunkPos);
    }
}
