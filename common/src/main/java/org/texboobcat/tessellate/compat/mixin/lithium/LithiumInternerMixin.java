package org.texboobcat.tessellate.compat.mixin.lithium;

import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.lithium.LockedHashSet;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

// A level's hoppers share one interner. Two regions adding at once can leave its set without a free
// slot, and every later search then loops forever.
@CompatMixin(mod = "lithium", versions = "[0.14.0-snapshot,0.15.4]")
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.lithium.common.util.deduplication.LithiumInterner",
    remap = false)
public abstract class LithiumInternerMixin {

    @Shadow
    @Final
    @Mutable
    private ObjectOpenHashSet<Object> canonicalStorage;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void tessellate$lockStorage(CallbackInfo ci) {
        this.canonicalStorage = new LockedHashSet<>();
    }
}
