package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.ConcurrentObject2ObjectMap;
import org.texboobcat.tessellate.region.EntityLeases;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;
import org.texboobcat.tessellate.region.SharedPlayerList;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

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

    @Shadow
    @Final
    @Mutable
    private List<ServerPlayer> players;

    @Shadow
    @Final
    @Mutable
    private Map<UUID, ServerPlayer> playersByUUID;

    @Shadow
    @Final
    @Mutable
    private Map<UUID, ServerStatsCounter> stats;

    @Shadow
    @Final
    @Mutable
    private Map<UUID, PlayerAdvancements> advancements;

    // Mods make fake players on workers, and each asks here for its stats and advancements.
    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$sharePlayers(CallbackInfo ci) {
        this.players = new SharedPlayerList<>();
        this.playersByUUID = new ConcurrentObject2ObjectMap<>();
        this.stats = new ConcurrentHashMap<>();
        this.advancements = new ConcurrentHashMap<>();
    }

    // Fake players of many machines share an id, and a second counter would lose the first's.
    @WrapMethod(method = "getPlayerStats")
    private ServerStatsCounter tessellate$readStatsOnce(Player player,
                                                        Operation<ServerStatsCounter> original) {
        ServerStatsCounter known = this.stats.get(player.getUUID());
        if (known != null) {
            return known;
        }
        synchronized (this.stats) {
            return original.call(player);
        }
    }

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
