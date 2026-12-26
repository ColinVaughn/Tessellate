package org.texboobcat.tessellate.mixin;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.CarriedEntities;

// See CarriedEntities.Progress.
@Mixin(LivingEntity.class)
public abstract class LivingEntityTravelMixin {

    @Inject(method = "travel", at = @At("RETURN"))
    private void tessellate$noteTravel(Vec3 input, CallbackInfo ci) {
        ((CarriedEntities.Ticked) this).tessellate$progress().travelled();
    }
}
