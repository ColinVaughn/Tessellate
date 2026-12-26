package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.SleepInBed;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.region.MissingChunks;

// Looks at a villager's bed before it checks how far away it is.
@Mixin(SleepInBed.class)
public abstract class SleepInBedMixin {

    @WrapMethod(method = "checkExtraStartConditions")
    private boolean tessellate$findBed(ServerLevel level, LivingEntity sleeper,
            Operation<Boolean> original) {
        return MissingChunks.remembering(() -> original.call(level, sleeper));
    }
}
