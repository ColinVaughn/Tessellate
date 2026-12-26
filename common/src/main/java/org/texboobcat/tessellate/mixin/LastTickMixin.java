package org.texboobcat.tessellate.mixin;

import net.minecraft.world.level.block.entity.BeaconBlockEntity;
import net.minecraft.world.level.block.entity.ConduitBlockEntity;
import net.minecraft.world.level.block.entity.DaylightDetectorBlockEntity;
import net.minecraft.world.level.block.entity.trialspawner.TrialSpawnerData;
import net.minecraft.world.level.block.entity.vault.VaultServerData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.texboobcat.tessellate.region.PeriodicTurns;

// Remembers when each block entity that acts periodically last ticked; see PeriodicTurns.
@Mixin({BeaconBlockEntity.class, ConduitBlockEntity.class, DaylightDetectorBlockEntity.class,
    TrialSpawnerData.class, VaultServerData.class})
public abstract class LastTickMixin implements PeriodicTurns.Keeper {

    @Unique
    private long tessellate$lastTick = PeriodicTurns.NEVER;

    @Unique
    private long tessellate$thisTick = PeriodicTurns.NEVER;

    @Override
    public void tessellate$beginTick(long now) {
        if (now != this.tessellate$thisTick) {
            this.tessellate$lastTick = this.tessellate$thisTick;
            this.tessellate$thisTick = now;
        }
    }

    @Override
    public long tessellate$turnTime(long now, int period, long offset) {
        tessellate$beginTick(now);
        return PeriodicTurns.gameTime(now, this.tessellate$lastTick, period, offset);
    }
}
