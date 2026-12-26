package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.region.MissingChunks;

// An entity that is teleported in its sleep looks for the bed it lay in.
@Mixin(LivingEntity.class)
public abstract class SleepingEntityMixin {

    @WrapMethod(method = "checkBedExists")
    private boolean tessellate$findBed(Operation<Boolean> original) {
        return MissingChunks.remembering(() -> original.call());
    }
}
