package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.behavior.SetClosestHomeAsWalkTarget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.PausedSearch;

@Mixin(SetClosestHomeAsWalkTarget.class)
public abstract class SetClosestHomeAsWalkTargetMixin {

    @ModifyReturnValue(
        method = "create",
        at = @At("RETURN"))
    private static BehaviorControl<PathfinderMob> tessellate$pauseBetweenSearches(
            BehaviorControl<PathfinderMob> search) {
        return PausedSearch.of(search);
    }
}
