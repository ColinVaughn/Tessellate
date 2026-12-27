package org.texboobcat.tessellate.compat.mixin.quark;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.Animal;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.compat.quark.ConcurrentWeakHashMap;
import org.texboobcat.tessellate.compat.quark.FreePlayers;

import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

@CompatMixin(mod = "quark", versions = "[4.1-473,4.1-491]")
@Pseudo
@Mixin(targets = "org.violetmoon.quark.content.automation.module.FeedingTroughModule", remap = false)
public abstract class QuarkFeedingTroughMixin {

    @Shadow
    @Final
    @Mutable
    private static WeakHashMap<Animal, Object> NEARBY_TROUGH_CACHE;

    @Shadow
    @Final
    @Mutable
    private static Set<Object> FREE_FAKE_PLAYERS;

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void tessellate$sharedByRegions(CallbackInfo ci) {
        NEARBY_TROUGH_CACHE = new ConcurrentWeakHashMap<>();
        FREE_FAKE_PLAYERS = new FreePlayers<>();
    }

    // Checking an entry reads its trough and moves its fake player, which may be in another region.
    @WrapOperation(method = "modifyTempt", at = @At(value = "INVOKE",
        target = "Ljava/util/WeakHashMap;entrySet"))
    private static Set<Map.Entry<Animal, Object>> tessellate$onlyOwnTrough(
            WeakHashMap<Animal, Object> cache, Operation<Set<Map.Entry<Animal, Object>>> original,
            @Local Animal animal) {
        return cache instanceof ConcurrentWeakHashMap<Animal, Object> shared
            ? shared.entriesFor(animal, Entity::isRemoved)
            : original.call(cache);
    }
}
