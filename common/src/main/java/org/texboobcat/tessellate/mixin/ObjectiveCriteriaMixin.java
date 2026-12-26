package org.texboobcat.tessellate.mixin;

import net.minecraft.world.scores.criteria.ObjectiveCriteria;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// Every statistic adds itself when it is first counted, in any region.
@Mixin(ObjectiveCriteria.class)
public abstract class ObjectiveCriteriaMixin {

    @Shadow
    @Final
    @Mutable
    private static Map<String, ObjectiveCriteria> CRITERIA_CACHE;

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void tessellate$makeConcurrent(CallbackInfo ci) {
        CRITERIA_CACHE = new ConcurrentHashMap<>(CRITERIA_CACHE);
    }
}
