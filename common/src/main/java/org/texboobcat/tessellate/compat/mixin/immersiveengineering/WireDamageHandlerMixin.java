package org.texboobcat.tessellate.compat.mixin.immersiveengineering;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.objects.Object2DoubleMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.region.MainThreadCalls;

import java.util.List;

// An entity touching a wire reads the network's energy paths, and calculates missing ones.
@CompatMixin(mod = "immersiveengineering", versions = "[12.0.0-182,12.4.2-194]")
@Pseudo
@Mixin(targets = "blusunrize.immersiveengineering.api.wires.localhandlers.WireDamageHandler",
    remap = false)
public abstract class WireDamageHandlerMixin {

    @WrapMethod(method = "getAvailableEnergy")
    private List<Object> tessellate$findSourcesOnMain(@Coerce Object energy, @Coerce Object target,
                                                      Operation<List<Object>> original) {
        // No energy sources means no damage this time.
        return MainThreadCalls.onMainThread(() -> original.call(energy, target), List::of);
    }

    @WrapOperation(method = "onCollided", at = @At(value = "INVOKE",
        target = "Lit/unimi/dsi/fastutil/objects/Object2DoubleMap;mergeDouble"))
    private double tessellate$countOnMain(Object2DoubleMap<Object> transferred, Object wire,
                                          double energy, @Coerce Object sum,
                                          Operation<Double> original) {
        if (TessellateApi.isWorkerThread()) {
            TessellateApi.executeOnMainThread(
                () -> original.call(transferred, wire, energy, sum));
            return energy;
        }
        return original.call(transferred, wire, energy, sum);
    }
}
