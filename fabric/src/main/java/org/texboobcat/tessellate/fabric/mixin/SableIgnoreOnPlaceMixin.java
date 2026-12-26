package org.texboobcat.tessellate.fabric.mixin;

import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.region.RegionWorkers;

// While Sable moves blocks between the world and a sub-level on the main thread, a flag in the level
// keeps them from running onPlace. Without this the blocks regions place meanwhile do not run it
// either. NeoForge's counterpart is BlockSnapshotLevelMixin. Priority is above Sable's 1000, whose
// mixin adds the method.
@Mixin(value = Level.class, priority = 2000)
public abstract class SableIgnoreOnPlaceMixin {

    @SuppressWarnings("target")
    @Inject(method = "sable$isIgnoreOnPlace", at = @At("HEAD"), cancellable = true, remap = false,
        require = 0)
    private void tessellate$onlyOnTheMainThread(CallbackInfoReturnable<Boolean> cir) {
        if (RegionWorkers.isWorkerThread()) {
            cir.setReturnValue(false);
        }
    }
}
