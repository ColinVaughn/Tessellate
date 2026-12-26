package org.texboobcat.tessellate.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.trialspawner.TrialSpawner;
import net.minecraft.world.level.block.entity.trialspawner.TrialSpawnerData;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.PeriodicTurns;

// Notes every tick for TrialSpawnerDataMixin. Each state asks for turns of its own or for none, so
// the time a state last asked is no sign of a missed turn.
@Mixin(TrialSpawner.class)
public abstract class TrialSpawnerMixin {

    @Shadow
    @Final
    private TrialSpawnerData data;

    @Inject(method = "tickServer", at = @At("HEAD"))
    private void tessellate$noteTick(ServerLevel level, BlockPos pos, boolean ominous,
                                     CallbackInfo ci) {
        ((PeriodicTurns.Keeper) this.data).tessellate$beginTick(level.getGameTime());
    }
}
