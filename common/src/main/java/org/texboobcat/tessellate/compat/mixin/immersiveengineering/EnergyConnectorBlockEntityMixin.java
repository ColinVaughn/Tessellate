package org.texboobcat.tessellate.compat.mixin.immersiveengineering;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

// The main thread moves energy along the wires while machines in regions fill and drain the
// connectors.
@CompatMixin(mod = "immersiveengineering", versions = "[12.0.0-182,12.4.2-194]")
@Pseudo
@Mixin(targets = "blusunrize.immersiveengineering.common.blocks.metal.EnergyConnectorBlockEntity",
    remap = false)
public abstract class EnergyConnectorBlockEntityMixin {

    @WrapOperation(method = "insertEnergy", at = @At(value = "INVOKE",
        target = "Lblusunrize/immersiveengineering/api/energy/MutableEnergyStorage;receiveEnergy(IZ)I"))
    private int tessellate$insertLocked(@Coerce Object storage, int amount, boolean simulate,
                                        Operation<Integer> original) {
        synchronized (storage) {
            return original.call(storage, amount, simulate);
        }
    }

    @WrapOperation(method = {"extractEnergy", "tickServer"}, at = @At(value = "INVOKE",
        target = "Lblusunrize/immersiveengineering/api/energy/MutableEnergyStorage;extractEnergy(IZ)I"))
    private int tessellate$extractLocked(@Coerce Object storage, int amount, boolean simulate,
                                         Operation<Integer> original) {
        synchronized (storage) {
            return original.call(storage, amount, simulate);
        }
    }
}
