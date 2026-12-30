package org.texboobcat.tessellate.mixin;

import it.unimi.dsi.fastutil.objects.Object2BooleanMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.server.level.PlayerMap;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collections;
import java.util.Set;

// Regions iterate the players to find who sees a chunk while the main thread adds or removes one.
@Mixin(PlayerMap.class)
public abstract class PlayerMapMixin {

    @Shadow
    @Final
    private Object2BooleanMap<ServerPlayer> players;

    @Unique
    private volatile Set<ServerPlayer> tessellate$all = Set.of();

    @Inject(method = {"addPlayer", "removePlayer"}, at = @At("RETURN"))
    private void tessellate$copyPlayers(CallbackInfo ci) {
        this.tessellate$all =
            Collections.unmodifiableSet(new ObjectOpenHashSet<>(this.players.keySet()));
    }

    @WrapMethod(method = "getAllPlayers")
    private Set<ServerPlayer> tessellate$getAllPlayers(Operation<Set<ServerPlayer>> original) {
        return this.tessellate$all;
    }
}
