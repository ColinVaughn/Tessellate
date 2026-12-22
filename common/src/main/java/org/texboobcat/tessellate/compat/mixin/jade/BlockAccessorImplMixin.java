package org.texboobcat.tessellate.compat.mixin.jade;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

// Jade runs server data providers on the main thread, unleased, while the region that owns the
// target block may be mid-tick in asynchronous mode. Providers read block entities and
// inventories. Lease the target chunk before the provider lookup. The lambda name is
// javac-assigned, so this is pinned to the audited releases: 15.6.0 to 15.11.0 on NeoForge and
// 15.7.0 to 15.11.1 on Fabric, whose handleRequest code is identical.
@CompatMixin(mod = "jade", versions = "[15.6.0,15.11.1]")
@Pseudo
@Mixin(targets = "snownee.jade.impl.BlockAccessorImpl", remap = false)
public abstract class BlockAccessorImplMixin {

    @Inject(method = "lambda$handleRequest$0", at = @At(value = "INVOKE",
        target = "Lsnownee/jade/impl/WailaCommonRegistration;instance()Lsnownee/jade/impl/WailaCommonRegistration;"))
    private static void tessellate$leaseRegion(CallbackInfo ci, @Local ServerLevel level,
                                               @Local BlockPos pos) {
        TessellateApi.leaseRegion(level, pos, 0);
    }
}
