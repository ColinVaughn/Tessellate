package org.texboobcat.tessellate.mixin;

import net.minecraft.stats.Stat;
import net.minecraft.stats.StatType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// Filled as players use, mine and kill things, in all regions.
@Mixin(StatType.class)
public abstract class StatTypeMixin {

    @Shadow
    @Final
    @Mutable
    private Map<Object, Stat<?>> map;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$makeConcurrent(CallbackInfo ci) {
        this.map = new ConcurrentHashMap<>();
    }
}
