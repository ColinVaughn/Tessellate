package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.entity.ai.goal.MoveToBlockGoal;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.region.MissingChunks;

// These look at the target again in every tick. The two others do not call MoveToBlockGoal's own
// method; every other subclass in vanilla does.
@Mixin(value = MoveToBlockGoal.class,
    targets = {"net.minecraft.world.entity.animal.Turtle$TurtleGoToWaterGoal",
        "net.minecraft.world.entity.monster.Strider$StriderGoToLavaGoal"})
public abstract class MoveToBlockGoalMixin {

    @WrapMethod(method = "canContinueToUse")
    private boolean tessellate$findTarget(Operation<Boolean> original) {
        return MissingChunks.remembering(original::call);
    }
}
