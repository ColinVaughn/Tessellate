package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.level.block.entity.ConduitBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.PeriodicTurns;

// A conduit acts every 40th game tick, and takes that turn late if it did not tick then.
@Mixin(ConduitBlockEntity.class)
public abstract class ConduitBlockEntityMixin {

    @ModifyExpressionValue(
        method = "serverTick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getGameTime()J"))
    private static long tessellate$takeMissedTurn(
        long now, @Local(argsOnly = true) ConduitBlockEntity conduit) {
        return ((PeriodicTurns.Keeper) conduit).tessellate$turnTime(now, 40, 0L);
    }
}
