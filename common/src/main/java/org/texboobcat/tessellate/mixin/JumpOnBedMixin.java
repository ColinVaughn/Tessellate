package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.behavior.JumpOnBed;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.region.MissingChunks;

// A baby villager looks at the bed it is on its way to in every tick.
@Mixin(JumpOnBed.class)
public abstract class JumpOnBedMixin {

    @WrapMethod(method = "isBed")
    private boolean tessellate$findBed(ServerLevel level, BlockPos pos,
            Operation<Boolean> original) {
        return MissingChunks.remembering(() -> original.call(level, pos));
    }
}
