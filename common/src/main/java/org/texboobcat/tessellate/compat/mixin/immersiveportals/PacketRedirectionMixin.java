package org.texboobcat.tessellate.compat.mixin.immersiveportals;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.region.RegionWorkers;

// Logs a stack trace for each packet sent off the level's own thread, so for every packet an entity
// sends from its region. The state it guards is per thread, so region threads are safe.
@CompatMixin(mod = "immersive_portals_core", versions = "[6.0.3,6.0.7]")
@Pseudo
@Mixin(targets = "qouteall.imm_ptl.core.network.PacketRedirection", remap = false)
public abstract class PacketRedirectionMixin {

    @WrapOperation(method = "withForceRedirectAndGet", require = 0, at = @At(value = "INVOKE",
        target = "Lqouteall/imm_ptl/core/ducks/IEWorld;portal_getThread()Ljava/lang/Thread;"))
    private static Thread tessellate$regionsMaySend(@Coerce Object level,
                                                    Operation<Thread> original) {
        return RegionWorkers.isWorkerThread() ? Thread.currentThread() : original.call(level);
    }
}
