package org.texboobcat.tessellate.mixin;

import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// Every player object asks for paths in the save as it is made, and mods make fake players on
// workers. Two at once threw a ConcurrentModificationException.
@Mixin(LevelStorageSource.LevelStorageAccess.class)
public abstract class LevelStorageAccessMixin {

    @Shadow
    @Final
    @Mutable
    private Map<LevelResource, Path> resources;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$sharedPaths(CallbackInfo ci) {
        this.resources = new ConcurrentHashMap<>(this.resources);
    }
}
