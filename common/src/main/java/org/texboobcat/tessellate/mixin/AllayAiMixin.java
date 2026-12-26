package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.GlobalPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.animal.allay.AllayAi;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.region.MissingChunks;

// An allay looks at the note block it heard last, however far away.
@Mixin(AllayAi.class)
public abstract class AllayAiMixin {

    @WrapMethod(method = "shouldDepositItemsAtLikedNoteblock")
    private static boolean tessellate$findNoteBlock(LivingEntity allay, Brain<?> brain, GlobalPos pos,
            Operation<Boolean> original) {
        return MissingChunks.remembering(() -> original.call(allay, brain, pos));
    }
}
