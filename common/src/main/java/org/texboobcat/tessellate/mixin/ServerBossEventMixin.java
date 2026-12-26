package org.texboobcat.tessellate.mixin;

import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// A boss sends its health from its region, while the main thread adds and removes players that see it.
@Mixin(ServerBossEvent.class)
public abstract class ServerBossEventMixin {

    @Shadow
    @Final
    @Mutable
    private Set<ServerPlayer> players;

    @Shadow
    @Final
    @Mutable
    private Set<ServerPlayer> unmodifiablePlayers;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$makeConcurrent(CallbackInfo ci) {
        this.players = ConcurrentHashMap.newKeySet();
        this.unmodifiablePlayers = Collections.unmodifiableSet(this.players);
    }
}
