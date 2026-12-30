package org.texboobcat.tessellate.compat.mixin.mowziesmobs;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.texboobcat.tessellate.compat.mowziesmobs.LeaderMemory;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

// Rates every side of every nearby block in one tick. See WanderLeapGoalMixin.
@CompatMixin(mod = "mowziesmobs", versions = "[1.8,1.8.2]")
@Pseudo
@Mixin(targets = "com.bobmowzie.mowziesmobs.server.ai.ElokosaLeapGoal", remap = false)
public abstract class ElokosaLeapGoalMixin {

    @WrapMethod(method = "generateCandidates")
    private void tessellate$withOneLeader(Operation<Void> original) {
        if (!(this instanceof LeaderMemory memory)) {
            original.call();
            return;
        }
        memory.tessellate$rememberLeader(true);
        try {
            original.call();
        } finally {
            memory.tessellate$rememberLeader(false);
        }
    }
}
