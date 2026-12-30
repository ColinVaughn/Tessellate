package org.texboobcat.tessellate.compat.mixin.immersiveengineering;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.immersiveengineering.LockedHashMap;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.HashMap;

// The cache shared by all unpacking metal presses. See MetalPressPackingRecipeMixin for packing.
@CompatMixin(mod = "immersiveengineering", versions = "[12.0.0-182,12.4.2-194]")
@Pseudo
@Mixin(targets = "blusunrize.immersiveengineering.common.crafting.MetalPressPackingRecipes",
    remap = false)
public abstract class MetalPressPackingRecipesMixin {

    @Shadow
    @Final
    @Mutable
    private static HashMap<Object, Object> UNPACKING_CACHE;

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void tessellate$shareUnpacking(CallbackInfo ci) {
        UNPACKING_CACHE = new LockedHashMap<>();
    }
}
