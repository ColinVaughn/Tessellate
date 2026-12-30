package org.texboobcat.tessellate.compat.mixin.lithium;

import it.unimi.dsi.fastutil.longs.Long2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.lithium.LockedLongSet;
import org.texboobcat.tessellate.compat.lithium.SharedReadReferenceMap;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

// Read for every game event in any region, while the main thread adds and removes chunks and other
// regions add listeners.
@CompatMixin(mod = "lithium", versions = "[0.14.5,0.15.4]")
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.lithium.common.world.GameEventDispatcherStorage",
    remap = false)
public abstract class GameEventDispatcherStorageMixin {

    @Shadow
    @Final
    @Mutable
    private Long2ReferenceOpenHashMap<Object> storage;

    @Shadow
    @Final
    @Mutable
    private LongOpenHashSet loadedChunks;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void tessellate$shareChunks(CallbackInfo ci) {
        this.storage = new SharedReadReferenceMap<>();
        this.loadedChunks = new LockedLongSet();
    }
}
