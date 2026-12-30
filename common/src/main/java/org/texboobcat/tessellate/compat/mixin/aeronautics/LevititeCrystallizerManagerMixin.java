package org.texboobcat.tessellate.compat.mixin.aeronautics;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.ConcurrentListMap;
import org.texboobcat.tessellate.compat.create.SharedCollections;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.List;
import java.util.Map;

// Create Aeronautics: crystallizing levitite blend reads a level's list and queues blocks from its
// region, while the main thread drains the queue into that list.
@CompatMixin(mod = "aeronautics", versions = "[1.0.2,1.3.3]")
@Pseudo
@Mixin(targets = "dev.eriksonn.aeronautics.api.levitite_blend_crystallization."
    + "LevititeCrystallizerManager", remap = false)
public abstract class LevititeCrystallizerManagerMixin {

    @Shadow
    @Final
    @Mutable
    private static Map<Object, List<Object>> tickers;

    @Shadow
    @Final
    @Mutable
    private static List<Object> queuedTickers;

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void tessellate$shareTickers(CallbackInfo ci) {
        tickers = new ConcurrentListMap<>();
        queuedTickers = SharedCollections.handoverList();
    }
}
