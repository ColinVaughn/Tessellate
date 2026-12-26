package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.behavior.AcquirePoi;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.PausedSearch;

@Mixin(AcquirePoi.class)
public abstract class AcquirePoiMixin {

    @ModifyReturnValue(
        method = "create(Ljava/util/function/Predicate;"
            + "Lnet/minecraft/world/entity/ai/memory/MemoryModuleType;"
            + "Lnet/minecraft/world/entity/ai/memory/MemoryModuleType;ZLjava/util/Optional;)"
            + "Lnet/minecraft/world/entity/ai/behavior/BehaviorControl;",
        at = @At("RETURN"))
    private static BehaviorControl<PathfinderMob> tessellate$pauseBetweenSearches(
            BehaviorControl<PathfinderMob> search) {
        return PausedSearch.of(search);
    }
}
