package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.EntityLeases;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;

// Saving a player reads what region workers write: ServerPlayer.tick and mob damage award stats
// and advancement progress, and mobs add effects. Autosave saves players before the saveAllChunks
// barrier, and logout saves one outside any lease, both while asynchronous regions can still be
// ticking. A stat added mid-save can throw from ServerStatsCounter.save, which crashes the server;
// an effect added mid-save fails the player data write.
@Mixin(PlayerList.class)
public abstract class PlayerListMixin {

    @Shadow
    @Final
    private MinecraftServer server;

    // Autosave quiesces for saveAllChunks right after this, so taking the barrier here only gives
    // up the overlap of player file writes with the end of region ticks already in flight.
    @WrapMethod(method = "saveAll")
    private void tessellate$runPlayerSaveBoundary(Operation<Void> original) {
        if (Config.regionsEnabled && this.tessellate$onServerThread()) {
            MainThreadBoundaries.measure(MainThreadBoundaries.Boundary.SAVE_BARRIER,
                "global/main", () -> {
                    RegionTracker.quiesceAndDrain();
                    original.call();
                });
            return;
        }
        original.call();
    }

    // Logout saves and removes one player, so lease it rather than wait for every region. At the
    // head, so NeoForge's logout event, which remove fires before the save, is covered too.
    @Inject(method = "remove", at = @At("HEAD"))
    private void tessellate$leaseLeavingPlayer(ServerPlayer player, CallbackInfo ci) {
        if (this.tessellate$onServerThread()) {
            EntityLeases.lease(player.serverLevel(), player);
        }
    }

    @Unique
    private boolean tessellate$onServerThread() {
        return !RegionWorkers.isWorkerThread() && this.server.isSameThread();
    }
}
