package org.texboobcat.tessellate.compat.mixin.mowziesmobs;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.texboobcat.tessellate.compat.mowziesmobs.LeaderMemory;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

// getLeader() searches all nearby entities, and was called twice per side of each block.
@CompatMixin(mod = "mowziesmobs", versions = "[1.8,1.8.2]")
@Pseudo
@Mixin(targets = "com.bobmowzie.mowziesmobs.server.entity.elokosa.EntityElokosa$WanderLeapGoal",
    remap = false)
public abstract class WanderLeapGoalMixin implements LeaderMemory {

    @Unique
    private boolean tessellate$remembers;
    @Unique
    private boolean tessellate$looked;
    @Unique
    private LivingEntity tessellate$leader;

    @Override
    public void tessellate$rememberLeader(boolean remember) {
        this.tessellate$remembers = remember;
        this.tessellate$looked = false;
        this.tessellate$leader = null;
    }

    @WrapOperation(method = "scoreJump", at = @At(value = "INVOKE",
        target = "Lcom/bobmowzie/mowziesmobs/server/entity/elokosa/EntityElokosaFollower;getLeader()Lnet/minecraft/world/entity/LivingEntity;"))
    private LivingEntity tessellate$lookOnce(@Coerce Object follower,
                                             Operation<LivingEntity> original) {
        if (!this.tessellate$remembers) {
            return original.call(follower);
        }
        if (!this.tessellate$looked) {
            this.tessellate$leader = original.call(follower);
            this.tessellate$looked = true;
        }
        return this.tessellate$leader;
    }
}
