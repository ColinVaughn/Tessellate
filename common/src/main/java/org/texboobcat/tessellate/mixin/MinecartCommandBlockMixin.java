package org.texboobcat.tessellate.mixin;

import net.minecraft.world.entity.vehicle.MinecartCommandBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.CommandReplays;
import org.texboobcat.tessellate.region.RegionWorkers;

// A command-block minecart is activated from its own entity tick on a region worker; like a
// command block, its command can reach anything, so activation runs on the main thread.
@Mixin(MinecartCommandBlock.class)
public abstract class MinecartCommandBlockMixin {

    @Inject(method = "activateMinecart", at = @At("HEAD"), cancellable = true)
    private void tessellate$activateOnMainThread(int x, int y, int z, boolean powered,
                                               CallbackInfo ci) {
        if (!powered || !RegionWorkers.isWorkerThread()) {
            return;
        }
        MinecartCommandBlock self = (MinecartCommandBlock) (Object) this;
        CommandReplays.defer(() -> {
            if (!self.isRemoved()) {
                self.activateMinecart(x, y, z, true);
            }
        });
        ci.cancel();
    }
}
