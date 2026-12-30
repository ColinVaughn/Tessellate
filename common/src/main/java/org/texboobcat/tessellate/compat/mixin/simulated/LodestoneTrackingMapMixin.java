package org.texboobcat.tessellate.compat.mixin.simulated;

import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.SharedObjectOpenHashSet;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

// Create Aeronautics: navigation tables and compasses search these lodestones in their regions,
// while the main thread removes missing ones and players add new ones.
@CompatMixin(mod = "simulated", versions = "[1.0.2,1.3.3]")
@Pseudo
@Mixin(targets = "dev.simulated_team.simulated.content.navigation_targets."
    + "lodestone_compass_compatability.LodestoneTrackingMap", remap = false)
public abstract class LodestoneTrackingMapMixin {

    @Shadow
    @Final
    @Mutable
    private ObjectOpenHashSet<Object> lodestoneInformationSet;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void tessellate$shareLodestones(CallbackInfo ci) {
        this.lodestoneInformationSet = new SharedObjectOpenHashSet<>(this.lodestoneInformationSet);
    }
}
