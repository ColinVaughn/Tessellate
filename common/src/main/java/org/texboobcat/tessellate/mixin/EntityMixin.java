package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.PortalProcessor;
import net.minecraft.world.entity.RelativeMovement;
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

// Long-distance and cross-dimension teleports are handed back to the main thread.
@Mixin(Entity.class)
public abstract class EntityMixin {

    @Inject(method = "changeDimension", at = @At("HEAD"), cancellable = true)
    private void tessellate$deferDimensionChange(DimensionTransition transition,
                                               CallbackInfoReturnable<Entity> cir) {
        if (!Config.asyncRegionLoops || !RegionWorkers.isWorkerThread()) {
            return;
        }
        Entity self = (Entity) (Object) this;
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
        if (!Config.asyncRegionLoops || !RegionWorkers.isWorkerThread()) {
            return;
        }
        Entity self = (Entity) (Object) this;
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.TELEPORT_DIMENSION,
            () -> self.teleportTo(level, x, y, z, movement, yaw, pitch));
        cir.setReturnValue(true);
    }

    // Resolving a destination writes to the target level (nether portal POI search and portal
    // creation, the end platform), so on a worker it moves to the main thread.
    @WrapOperation(method = "handlePortal", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/PortalProcessor;getPortalDestination("
            + "Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/Entity;)"
            + "Lnet/minecraft/world/level/portal/DimensionTransition;"))
    private DimensionTransition tessellate$deferPortalDestination(PortalProcessor processor,
            ServerLevel level, Entity entity, Operation<DimensionTransition> original) {
        if (!Config.asyncRegionLoops || !RegionWorkers.isWorkerThread()) {
            return original.call(processor, level, entity);
        }
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.TELEPORT_DIMENSION,
            () -> tessellate$travelThroughPortal(processor, level, entity));
        // A null destination makes vanilla skip the teleport on the worker.
        return null;
    }

    @Unique
    private static void tessellate$travelThroughPortal(PortalProcessor processor, ServerLevel level,
                                            Entity entity) {
        if (entity.isRemoved() || entity.level() != level) {
            return;
        }
        DimensionTransition transition = processor.getPortalDestination(level, entity);
        if (transition == null) {
            return;
        }
        ServerLevel target = transition.newLevel();
        if (level.getServer().isLevelEnabled(target)
            && (target.dimension() == level.dimension()
                || entity.canChangeDimensions(level, target))) {
            entity.changeDimension(transition);
        }
    }

    @Inject(method = "teleportTo(DDD)V", at = @At("HEAD"), cancellable = true)
    private void tessellate$deferLocalTeleport(double x, double y, double z, CallbackInfo ci) {
        // InlineTeleports: an in-region randomTeleport must move now so vanilla can validate it.
        if (!Config.asyncRegionLoops || !RegionWorkers.isWorkerThread()
            || InlineTeleports.active()) {
            return;
        }
        Entity self = (Entity) (Object) this;
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.TELEPORT_DIMENSION,
            () -> self.teleportTo(x, y, z));
        ci.cancel();
    }
}
