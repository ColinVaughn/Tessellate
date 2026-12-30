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

import java.util.Map;

// All metal presses with the same packing mold share this recipe, and its cache.
@CompatMixin(mod = "immersiveengineering", versions = "[12.0.0-182,12.4.2-194]")
@Pseudo
@Mixin(targets = "blusunrize.immersiveengineering.common.crafting."
    + "MetalPressPackingRecipes$MetalPressPackingRecipe", remap = false)
public abstract class MetalPressPackingRecipeMixin {

    @Shadow
    @Final
    @Mutable
    private Map<Object, Object> PACKING_CACHE;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void tessellate$sharePacking(CallbackInfo ci) {
        this.PACKING_CACHE = new LockedHashMap<>();
    }
}
