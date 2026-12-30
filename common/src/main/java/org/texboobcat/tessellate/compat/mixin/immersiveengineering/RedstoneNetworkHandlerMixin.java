package org.texboobcat.tessellate.compat.mixin.immersiveengineering;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.texboobcat.tessellate.compat.immersiveengineering.WireNetworks;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

// A signal change updates every connector on the wires, also in other regions.
@CompatMixin(mod = "immersiveengineering", versions = "[12.0.0-182,12.4.2-194]")
@Pseudo
@Mixin(targets = "blusunrize.immersiveengineering.api.wires.redstone.RedstoneNetworkHandler",
    remap = false)
public abstract class RedstoneNetworkHandlerMixin {

    @WrapMethod(method = "updateValues")
    private void tessellate$updateOnMain(Operation<Void> original) {
        WireNetworks.change(original::call);
    }
}
