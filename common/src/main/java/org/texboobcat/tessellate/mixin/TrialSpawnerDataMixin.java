package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.trialspawner.TrialSpawnerData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.PeriodicTurns;

// A trial spawner looks for players every 20th game tick and ejects a reward every 30th, and takes
// either turn late if it did not tick then.
@Mixin(TrialSpawnerData.class)
public abstract class TrialSpawnerDataMixin {

    @Shadow
    protected long cooldownEndsAt;

    @ModifyExpressionValue(
        method = "tryDetectPlayers",
        at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/server/level/ServerLevel;getGameTime()J"))
    private long tessellate$detectLate(long now, @Local(argsOnly = true) BlockPos pos) {
        return ((PeriodicTurns.Keeper) this).tessellate$turnTime(now, 20, pos.asLong());
    }

    // Counted from the start of the cooldown.
    @ModifyExpressionValue(
        method = "isReadyToEjectItems",
        at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;getGameTime()J"))
    private long tessellate$ejectLate(long now, @Local(argsOnly = true) float interval,
                                      @Local(argsOnly = true) int cooldownLength) {
        return ((PeriodicTurns.Keeper) this).tessellate$turnTime(now, Math.max(1, (int) interval),
            cooldownLength - this.cooldownEndsAt);
    }
}
