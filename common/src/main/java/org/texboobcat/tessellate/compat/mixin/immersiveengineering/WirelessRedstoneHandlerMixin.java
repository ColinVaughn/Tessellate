package org.texboobcat.tessellate.compat.mixin.immersiveengineering;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// Shared by all radio towers of a level.
@CompatMixin(mod = "immersiveengineering", versions = "[12.0.0-182,12.4.2-194]")
@Pseudo
@Mixin(targets = "blusunrize.immersiveengineering.api.wires.redstone.WirelessRedstoneHandler",
    remap = false)
public abstract class WirelessRedstoneHandlerMixin {

    @Shadow
    @Final
    @Mutable
    private Map<Object, Object> registeredComponents;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$shareTowers(CallbackInfo ci) {
        this.registeredComponents = new ConcurrentHashMap<>();
    }
}
