package org.texboobcat.tessellate.compat.mixin.hungerstrike;

import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// Hunger Strike keeps every player's hunger in one static HashMap, which the client and server
// threads both write in singleplayer. ExtendedPlayer is rebuilt on every call, so the map has to
// stay static. Keys and values are never null.
@CompatMixin(mod = "hungerstrike", versions = "[9.0.0]")
@Pseudo
@Mixin(targets = "com.texelsaurus.minecraft.hungerstrike.ExtendedPlayer", remap = false)
public abstract class ExtendedPlayerMixin {

    @Shadow
    private static Map<Player, Integer> startHungerMap;

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void tessellate$concurrentStartHunger(CallbackInfo ci) {
        startHungerMap = new ConcurrentHashMap<>();
    }
}
