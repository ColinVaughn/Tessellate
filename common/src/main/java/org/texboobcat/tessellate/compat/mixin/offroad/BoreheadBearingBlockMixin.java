package org.texboobcat.tessellate.compat.mixin.offroad;

import it.unimi.dsi.fastutil.objects.ObjectList;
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

// Create Aeronautics: as SimBlockMovementChecksMixin, for borehead bearings.
@CompatMixin(mod = "offroad", versions = "[1.0.2,1.3.3]")
@Pseudo
@Mixin(targets = "dev.ryanhcode.offroad.content.blocks.borehead_bearing.BoreheadBearingBlock",
    remap = false)
public abstract class BoreheadBearingBlockMixin {

    @Shadow
    @Final
    @Mutable
    private static ObjectList<BlockPos> TEMP_POSITIONS;

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void tessellate$ownListPerThread(CallbackInfo ci) {
        TEMP_POSITIONS = new PerThreadObjectList<>();
    }
}
