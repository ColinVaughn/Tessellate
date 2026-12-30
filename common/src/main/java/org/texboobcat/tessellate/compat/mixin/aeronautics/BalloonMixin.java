package org.texboobcat.tessellate.compat.mixin.aeronautics;

import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.ControllerPlaced;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// Create Aeronautics: burners join and leave a balloon in their regions while the main thread
// iterates them.
@CompatMixin(mod = "aeronautics", versions = "[1.0.2,1.3.3]")
@Pseudo
@Mixin(targets = "dev.eriksonn.aeronautics.content.blocks.hot_air.balloon.Balloon", remap = false)
public abstract class BalloonMixin implements ControllerPlaced {

    @Shadow
    @Final
    @Mutable
    protected Set<Object> heaters;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void tessellate$shareHeaters(CallbackInfo ci) {
        Set<Object> shared = ConcurrentHashMap.newKeySet();
        shared.addAll(this.heaters);
        this.heaters = shared;
    }

    @Shadow
    public abstract BlockPos getControllerPos();

    @Override
    public BlockPos tessellate$controllerPos() {
        return getControllerPos();
    }
}
