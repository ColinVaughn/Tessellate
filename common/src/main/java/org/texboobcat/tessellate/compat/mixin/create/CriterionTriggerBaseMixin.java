package org.texboobcat.tessellate.compat.mixin.create;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.create.CreatePatches;
import org.texboobcat.tessellate.compat.create.SharedCollections;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.Map;

// Machines award their owner from any region. The sets in here are CreatePatches' part.
@CompatMixin(mod = CreatePatches.MOD_ID, versions = CreatePatches.VERSIONS)
@Pseudo
@Mixin(targets = "com.simibubi.create.foundation.advancement.CriterionTriggerBase", remap = false)
public abstract class CriterionTriggerBaseMixin {

    @Shadow
    @Final
    @Mutable
    protected Map<Object, Object> listeners;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$sharedListeners(CallbackInfo ci) {
        this.listeners = SharedCollections.concurrentMap();
    }
}
