package org.texboobcat.tessellate.neoforge.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Collections;
import java.util.List;

// NeoForge hands out a view that it made of the list which PlayerListMixin replaces.
@Mixin(PlayerList.class)
public abstract class PlayerListViewMixin {

    @Shadow
    @Final
    private List<ServerPlayer> players;

    @ModifyReturnValue(method = "getPlayers", at = @At("RETURN"))
    private List<ServerPlayer> tessellate$viewOfSharedPlayers(List<ServerPlayer> view) {
        return Collections.unmodifiableList(this.players);
    }
}
