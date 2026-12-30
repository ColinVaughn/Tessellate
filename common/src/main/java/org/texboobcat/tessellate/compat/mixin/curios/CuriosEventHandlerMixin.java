package org.texboobcat.tessellate.compat.mixin.curios;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.curios.PerThreadMap;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.Map;

// Caches for one tick whether a player wears an enderman mask. An enderman in one region could
// clear it while another reads it.
@CompatMixin(mod = "curios", versions = "[9.2.0,9.6.1]")
@Pseudo
@Mixin(targets = "top.theillusivec4.curios.common.event.CuriosEventHandler", remap = false)
public abstract class CuriosEventHandlerMixin {

    @Shadow
    static Map<Object, Object> enderManMaskCache;

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void tessellate$cachePerThread(CallbackInfo ci) {
        enderManMaskCache = new PerThreadMap<>();
    }
}
