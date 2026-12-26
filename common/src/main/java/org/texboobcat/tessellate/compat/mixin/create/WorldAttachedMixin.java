package org.texboobcat.tessellate.compat.mixin.create;

import net.minecraft.world.level.LevelAccessor;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.compat.create.CreatePatches;
import org.texboobcat.tessellate.compat.create.SharedCollections;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

// Create ships this class, and keeps most of what it knows about a level in one of these.
@CompatMixin(mod = CreatePatches.MOD_ID, versions = CreatePatches.VERSIONS)
@Pseudo
@Mixin(targets = "net.createmod.catnip.data.WorldAttached", remap = false)
public abstract class WorldAttachedMixin {

    @Shadow
    static List<Object> allMaps;

    @Shadow
    @Final
    @Mutable
    private Map<LevelAccessor, Object> attached;

    @Shadow
    @Final
    private Function<LevelAccessor, Object> factory;

    // Filled as classes load, on any thread, while the main thread goes through it.
    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void tessellate$sharedMaps(CallbackInfo ci) {
        allMaps = new SharedCollections.QueueList<>();
    }

    // The list has the map that this replaces too, until that is collected.
    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$sharedByLevel(CallbackInfo ci) {
        this.attached = new SharedCollections.WeakByLevel<>();
        allMaps.add(new WeakReference<>(this.attached));
    }

    // Two regions that ask first must get the same one.
    @Inject(method = "get", at = @At("HEAD"), cancellable = true)
    private void tessellate$makeOnce(LevelAccessor level, CallbackInfoReturnable<Object> cir) {
        if (this.attached instanceof SharedCollections.WeakByLevel<LevelAccessor, Object> shared) {
            cir.setReturnValue(shared.get(level, this.factory));
        }
    }
}
