package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.level.block.DaylightDetectorBlock;
import net.minecraft.world.level.block.entity.DaylightDetectorBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.PeriodicTurns;

// A daylight detector updates every 20th game tick, and does so late if it did not tick then.
@Mixin(DaylightDetectorBlock.class)
public abstract class DaylightDetectorBlockMixin {

    @ModifyExpressionValue(
        method = "tickEntity",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getGameTime()J"))
    private static long tessellate$takeMissedTurn(
        long now, @Local(argsOnly = true) DaylightDetectorBlockEntity detector) {
        return ((PeriodicTurns.Keeper) detector).tessellate$turnTime(now, 20, 0L);
    }
}
