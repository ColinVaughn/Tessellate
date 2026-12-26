package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.world.level.storage.PrimaryLevelData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.RegionWorkers;

// Shows a region the game time its tick began at. The time goes on meanwhile if the region is slow,
// and scheduled ticks, hoppers and pistons compare times within a tick. Other dimensions ask here
// too.
@Mixin(PrimaryLevelData.class)
public abstract class PrimaryLevelDataMixin {

    @ModifyReturnValue(method = "getGameTime", at = @At("RETURN"))
    private long tessellate$timeOfRegionTick(long gameTime) {
        return RegionWorkers.gameTime(gameTime);
    }
}
