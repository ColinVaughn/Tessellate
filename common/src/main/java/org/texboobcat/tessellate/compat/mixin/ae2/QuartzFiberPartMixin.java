package org.texboobcat.tessellate.compat.mixin.ae2;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.region.MainThreadCalls;

// A quartz fiber connects two networks in two steps. AE2 fails if it looks up the networks sharing
// energy between them, so the main thread answers no worker calls until both are done.
@CompatMixin(mod = "ae2", versions = "[19.0.20-beta,19.2.20]")
@Pseudo
@Mixin(targets = "appeng.parts.networking.QuartzFiberPart", remap = false)
public abstract class QuartzFiberPartMixin {

    @WrapMethod(method = {"addToWorld", "removeFromWorld"})
    private void tessellate$changeBoth(Operation<Void> original) {
        MainThreadCalls.changeOnMainThread(() -> MainThreadCalls.undisturbed(original::call));
    }
}
