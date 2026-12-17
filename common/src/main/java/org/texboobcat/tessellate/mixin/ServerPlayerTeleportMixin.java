package org.texboobcat.tessellate.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.level.portal.DimensionTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.InlineTeleports;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.Set;

// EntityMixin's teleport deferral for players. ServerPlayer overrides each of these without
// calling super, so a worker reaching a player (an ender pearl landing, a modded teleporter
// block entity) would otherwise move them, and add their chunk ticket, off the main thread.
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerTeleportMixin {

    @Unique
    private static boolean tessellate$defer() {
        return Config.asyncRegionLoops && RegionWorkers.isWorkerThread();
    }

    @Inject(method = "changeDimension", at = @At("HEAD"), cancellable = true)
    private void tessellate$deferDimensionChange(DimensionTransition transition,
                                               CallbackInfoReturnable<Entity> cir) {
        if (!tessellate$defer()) {
            return;
        }
        ServerPlayer self = (ServerPlayer) (Object) this;
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.TELEPORT_DIMENSION,
            () -> self.changeDimension(transition));
        cir.setReturnValue(null);
    }

    @Inject(
        method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDD"
            + "Ljava/util/Set;FF)Z",
        at = @At("HEAD"), cancellable = true)
    private void tessellate$deferLevelTeleport(ServerLevel level, double x, double y, double z,
                                             Set<RelativeMovement> movement, float yaw, float pitch,
                                             CallbackInfoReturnable<Boolean> cir) {
        if (!tessellate$defer()) {
            return;
        }
        ServerPlayer self = (ServerPlayer) (Object) this;
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.TELEPORT_DIMENSION,
            () -> self.teleportTo(level, x, y, z, movement, yaw, pitch));
        cir.setReturnValue(true);
    }

    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDFF)V",
        at = @At("HEAD"), cancellable = true)
    private void tessellate$deferPlayerLevelTeleport(ServerLevel level, double x, double y,
                                                   double z, float yaw, float pitch,
                                                   CallbackInfo ci) {
        if (!tessellate$defer()) {
            return;
        }
        ServerPlayer self = (ServerPlayer) (Object) this;
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.TELEPORT_DIMENSION,
            () -> self.teleportTo(level, x, y, z, yaw, pitch));
        ci.cancel();
    }

    @Inject(method = "teleportTo(DDD)V", at = @At("HEAD"), cancellable = true)
    private void tessellate$deferLocalTeleport(double x, double y, double z, CallbackInfo ci) {
        if (!tessellate$defer() || InlineTeleports.active()) {
            return;
        }
        ServerPlayer self = (ServerPlayer) (Object) this;
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.TELEPORT_DIMENSION,
            () -> self.teleportTo(x, y, z));
        ci.cancel();
    }
}
