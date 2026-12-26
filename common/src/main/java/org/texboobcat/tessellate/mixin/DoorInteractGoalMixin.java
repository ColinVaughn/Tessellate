package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.entity.ai.goal.DoorInteractGoal;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.region.MissingChunks;

// Looks at a door again until the goal ends, however far away the mob is by then.
@Mixin(DoorInteractGoal.class)
public abstract class DoorInteractGoalMixin {

    @WrapMethod(method = "isOpen")
    private boolean tessellate$findDoor(Operation<Boolean> original) {
        return MissingChunks.remembering(() -> original.call());
    }

    @WrapMethod(method = "setOpen")
    private void tessellate$findDoorToMove(boolean open, Operation<Void> original) {
        MissingChunks.remembering(() -> original.call(open));
    }
}
