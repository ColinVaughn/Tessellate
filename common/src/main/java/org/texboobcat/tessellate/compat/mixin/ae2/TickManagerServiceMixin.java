package org.texboobcat.tessellate.compat.mixin.ae2;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

// The main thread ticks a network's machines from these queues, and regions wake machines up, such
// as a hopper filling an inscriber.
@CompatMixin(mod = "ae2", versions = "[19.0.20-beta,19.2.20]")
@Pseudo
@Mixin(targets = "appeng.me.service.TickManagerService", remap = false)
public abstract class TickManagerServiceMixin {

    // Callers ignore the return value.
    @WrapMethod(method = {"alertDevice", "sleepDevice", "wakeDevice"})
    private boolean tessellate$changeOnMain(@Coerce Object node, Operation<Boolean> original) {
        if (!TessellateApi.isWorkerThread()) {
            return original.call(node);
        }
        TessellateApi.executeOnMainThread(() -> original.call(node));
        return true;
    }
}
