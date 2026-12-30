package org.texboobcat.tessellate.compat.mixin.modernindustrialization;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.region.RegionWorkers;

// Notifies multiblock machines of block changes, but only on the server thread, so changes made on
// workers were missed. The listener only sets a flag.
@CompatMixin(mod = "modern_industrialization", versions = "[2.5.0,2.5.14]")
@Pseudo
@Mixin(targets = "aztech.modern_industrialization.machines.multiblocks.world.ChunkEventListeners",
    remap = false)
public abstract class ChunkEventListenersMixin {

    @WrapOperation(method = "onBlockStateChange", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/MinecraftServer;isSameThread()Z"))
    private static boolean tessellate$hearRegions(MinecraftServer server,
                                                  Operation<Boolean> original) {
        return RegionWorkers.isWorkerThread() || original.call(server);
    }
}
