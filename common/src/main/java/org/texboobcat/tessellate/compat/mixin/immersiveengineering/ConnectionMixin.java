package org.texboobcat.tessellate.compat.mixin.immersiveengineering;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.texboobcat.tessellate.compat.immersiveengineering.RemovableWire;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.region.RegionWorkers;

// A region looking up a wire's network can get one that the main thread is splitting, and would
// cache it for good. Only the main thread uses the removed mark; see GlobalWireNetworkMixin.
@CompatMixin(mod = "immersiveengineering", versions = "[12.0.0-182,12.4.2-194]")
@Pseudo
@Mixin(targets = "blusunrize.immersiveengineering.api.wires.Connection", remap = false)
public abstract class ConnectionMixin implements RemovableWire {

    @Unique
    private static final int TESSELLATE$NO_VERSION = -1;

    @Unique
    private boolean tessellate$removed;

    @Shadow
    private int cachedNetVersion;

    // Makes the next lookup check whether the wire is still in that network.
    @WrapMethod(method = "getContainingNet")
    @Coerce
    private Object tessellate$keepNoVersion(@Coerce Object nets, Operation<Object> original) {
        Object net = original.call(nets);
        if (RegionWorkers.isWorkerThread()) {
            this.cachedNetVersion = TESSELLATE$NO_VERSION;
        }
        return net;
    }

    @Override
    public boolean tessellate$isRemoved() {
        return this.tessellate$removed;
    }

    @Override
    public void tessellate$setRemoved(boolean removed) {
        this.tessellate$removed = removed;
    }
}
