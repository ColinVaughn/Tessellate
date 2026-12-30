package org.texboobcat.tessellate.neoforge.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.PartIndex;

@Mixin(Entity.class)
public abstract class PartMoveMixin {

    @Inject(method = "setBoundingBox", at = @At("TAIL"))
    private void tessellate$movePart(AABB box, CallbackInfo ci) {
        if (this instanceof PartIndex.Part part) {
            PartIndex.Place place = part.tessellate$place();
            if (place != null) {
                place.moved(box);
            }
        }
    }
}
