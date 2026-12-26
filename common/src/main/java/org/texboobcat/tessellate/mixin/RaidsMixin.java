package org.texboobcat.tessellate.mixin;

import net.minecraft.world.entity.raid.Raid;
import net.minecraft.world.entity.raid.Raids;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// Villagers and raiders look for a raid near them, while the main thread starts and ends raids.
@Mixin(Raids.class)
public abstract class RaidsMixin {

    @Shadow
    @Final
    @Mutable
    private Map<Integer, Raid> raidMap;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$makeConcurrent(CallbackInfo ci) {
        this.raidMap = new ConcurrentHashMap<>();
    }
}
