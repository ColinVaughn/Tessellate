package org.texboobcat.tessellate.compat.mixin.enderio;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// Every travel anchor reads this in its tick. One of the constructors loads the saved anchors.
@CompatMixin(mod = "enderio", versions = "[8.1.0,8.2.15-beta]")
@Pseudo
@Mixin(targets = "com.enderio.enderio.content.travel.TravelTargetSavedData", remap = false)
public abstract class TravelTargetSavedDataMixin {

    @Shadow
    @Final
    @Mutable
    private Map<Object, Object> travelTargets;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$shareTargets(CallbackInfo ci) {
        this.travelTargets = new ConcurrentHashMap<>(this.travelTargets);
    }
}
