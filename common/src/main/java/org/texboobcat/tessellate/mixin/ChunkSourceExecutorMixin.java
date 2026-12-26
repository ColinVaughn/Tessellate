package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.region.MainThreadCalls;

// Its tasks are the steps of the chunk system on the main thread. See MainThreadCalls.
@Mixin(targets = "net.minecraft.server.level.ServerChunkCache$MainThreadExecutor")
public abstract class ChunkSourceExecutorMixin {

    @WrapMethod(method = "pollTask")
    private boolean tessellate$holdMainThreadCalls(Operation<Boolean> original) {
        boolean held = MainThreadCalls.hold();
        try {
            return original.call();
        } finally {
            MainThreadCalls.release(held);
        }
    }
}
