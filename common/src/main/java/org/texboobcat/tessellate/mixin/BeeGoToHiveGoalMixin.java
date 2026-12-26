package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.entity.animal.Bee;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.region.MissingChunks;

// Looks at a bee's hive without checking how far away it is.
@Mixin(Bee.BeeGoToHiveGoal.class)
public abstract class BeeGoToHiveGoalMixin {

    @WrapMethod(method = "canBeeUse")
    private boolean tessellate$findHive(Operation<Boolean> original) {
        return MissingChunks.remembering(() -> original.call());
    }
}
