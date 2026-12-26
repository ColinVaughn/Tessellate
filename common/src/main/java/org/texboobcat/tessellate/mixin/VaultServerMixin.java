package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.level.block.entity.vault.VaultBlockEntity;
import net.minecraft.world.level.block.entity.vault.VaultServerData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.PeriodicTurns;

// A vault shows another item every 20th game tick, and does so late if it did not tick then.
@Mixin(VaultBlockEntity.Server.class)
public abstract class VaultServerMixin {

    // The first time only: the others are compared with a stored time, which a late tick passes.
    @ModifyExpressionValue(
        method = "tick",
        at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/server/level/ServerLevel;getGameTime()J"))
    private static long tessellate$takeMissedTurn(
        long now, @Local(argsOnly = true) VaultServerData data) {
        return ((PeriodicTurns.Keeper) data).tessellate$turnTime(now, 20, 0L);
    }
}
