package org.texboobcat.tessellate.compat.mixin.sable;

import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.compat.sable.SableHooks;
import org.texboobcat.tessellate.compat.sable.SablePatches;

// Sable keeps one set of scratch vectors per level for collisions between entities and sub-levels,
// and every entity that moves uses it. Two regions doing so at once threw entities across the
// world. Each worker gets a set of its own. Priority is above Sable's 1000, whose mixin adds the
// method.
@CompatMixin(mod = SablePatches.MOD_ID, versions = SablePatches.VERSIONS)
@Mixin(value = Level.class, priority = 2000)
public abstract class LevelReusedVectorsMixin {

    @SuppressWarnings("target")
    @Inject(method = "sable$getJOMLSink", at = @At("RETURN"), cancellable = true, remap = false,
        require = 0)
    private void tessellate$vectorsPerWorker(CallbackInfoReturnable<Object> cir) {
        cir.setReturnValue(SableHooks.scratchVectors(cir.getReturnValue()));
    }
}
