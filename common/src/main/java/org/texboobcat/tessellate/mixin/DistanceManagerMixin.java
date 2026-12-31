package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.DistanceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.region.MainThreadCalls;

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
}
