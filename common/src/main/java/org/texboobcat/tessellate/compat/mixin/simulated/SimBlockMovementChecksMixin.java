package org.texboobcat.tessellate.compat.mixin.simulated;

import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.PerThreadObjectList;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.List;

// Create Aeronautics: attached blocks are collected in one static list, which two regions
// assembling at once would both fill.
@CompatMixin(mod = "simulated", versions = "[1.0.2,1.3.3]")
@Pseudo
@Mixin(targets = "dev.simulated_team.simulated.index.SimBlockMovementChecks", remap = false)
public abstract class SimBlockMovementChecksMixin {

    @Shadow
    @Final
    @Mutable
    private static List<BlockPos> TEMP_DEFAULT_POSITIONS;

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void tessellate$ownListPerThread(CallbackInfo ci) {
        TEMP_DEFAULT_POSITIONS = new PerThreadObjectList<>();
    }
}
