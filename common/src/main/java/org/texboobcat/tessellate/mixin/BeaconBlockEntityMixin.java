package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BeaconBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.PeriodicTurns;

// A beacon acts every 80th game tick, and takes that turn late if it did not tick then.
@Mixin(BeaconBlockEntity.class)
public abstract class BeaconBlockEntityMixin {

    @ModifyExpressionValue(
        method = "tick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getGameTime()J"))
    private static long tessellate$takeMissedTurn(long now, @Local(argsOnly = true) Level level,
                                                  @Local(argsOnly = true) BeaconBlockEntity beacon) {
        return level.isClientSide ? now
            : ((PeriodicTurns.Keeper) beacon).tessellate$turnTime(now, 80, 0L);
    }
}
