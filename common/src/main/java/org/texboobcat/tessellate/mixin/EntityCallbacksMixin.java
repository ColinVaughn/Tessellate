package org.texboobcat.tessellate.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.DeferredEntityCallbacks;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionTurn;
import org.texboobcat.tessellate.region.RegionWorkers;
import org.texboobcat.tessellate.region.SectionLeases;

// An entity that crosses a section writes several level-wide containers that are not thread-safe,
// so a worker queues these callbacks and the main thread replays them; see DeferredEntityCallbacks.
// The level comes from entity.level(), as an inner-class mixin cannot reach the enclosing
// ServerLevel.
@Mixin(targets = "net.minecraft.server.level.ServerLevel$EntityCallbacks")
public abstract class EntityCallbacksMixin {

    @Inject(method = "onCreated", at = @At("HEAD"), cancellable = true, order = 900)
    private void tessellate$deferCreated(Entity entity, CallbackInfo ci) {
        tessellate$deferIfOffThread(entity, DeferredEntityCallbacks.Kind.CREATED, ci);
    }

    @Inject(method = "onDestroyed", at = @At("HEAD"), cancellable = true, order = 900)
    private void tessellate$deferDestroyed(Entity entity, CallbackInfo ci) {
        tessellate$deferIfOffThread(entity, DeferredEntityCallbacks.Kind.DESTROYED, ci);
    }

    @Inject(method = "onTickingStart", at = @At("HEAD"), cancellable = true, order = 900)
    private void tessellate$deferTickingStart(Entity entity, CallbackInfo ci) {
        tessellate$deferIfOffThread(entity, DeferredEntityCallbacks.Kind.TICKING_START, ci);
    }

    @Inject(method = "onTickingEnd", at = @At("HEAD"), cancellable = true, order = 900)
    private void tessellate$deferTickingEnd(Entity entity, CallbackInfo ci) {
        tessellate$deferIfOffThread(entity, DeferredEntityCallbacks.Kind.TICKING_END, ci);
    }

    @Inject(method = "onTrackingStart", at = @At("HEAD"), cancellable = true, order = 900)
    private void tessellate$deferTrackingStart(Entity entity, CallbackInfo ci) {
        tessellate$deferIfOffThread(entity, DeferredEntityCallbacks.Kind.TRACKING_START, ci);
    }

    @Inject(method = "onTrackingEnd", at = @At("HEAD"), cancellable = true, order = 900)
    private void tessellate$deferTrackingEnd(Entity entity, CallbackInfo ci) {
        tessellate$deferIfOffThread(entity, DeferredEntityCallbacks.Kind.TRACKING_END, ci);
    }

    @Inject(method = "onSectionChange", at = @At("HEAD"), cancellable = true, order = 900)
    private void tessellate$deferSectionChange(Entity entity, CallbackInfo ci) {
        tessellate$deferIfOffThread(entity, DeferredEntityCallbacks.Kind.SECTION_CHANGE, ci);
    }

    // Checks the thread and not the region binding, which serial ticking enters on the main thread
    // too.
    private static void tessellate$deferIfOffThread(Entity entity, DeferredEntityCallbacks.Kind kind,
                                                 CallbackInfo ci) {
        LevelRegionIndex index = tessellate$index(entity);
        if (index == null) {
            return;
        }
        if (RegionWorkers.isWorkerThread() || SectionLeases.isEditingForWorker()
            || index.deferredCallbacks().mustQueueBehind(entity)) {
            index.deferredCallbacks().defer(kind, entity);
            if (kind == DeferredEntityCallbacks.Kind.TICKING_START) {
                RegionTurn.madeEntity(entity);
            }
            ci.cancel();
        }
    }

    // At TAIL, so that a deferred callback updates the region when it is replayed, together with
    // the level's own lists.

    @Inject(method = "onTickingStart", at = @At("TAIL"))
    private void tessellate$onTickingStart(Entity entity, CallbackInfo ci) {
        LevelRegionIndex index = tessellate$index(entity);
        if (index != null) {
            index.onEntityStartTicking(entity);
        }
    }

    @Inject(method = "onTickingEnd", at = @At("TAIL"))
    private void tessellate$onTickingEnd(Entity entity, CallbackInfo ci) {
        LevelRegionIndex index = tessellate$index(entity);
        if (index != null) {
            index.onEntityStopTicking(entity);
        }
    }

    @Inject(method = "onSectionChange", at = @At("TAIL"))
    private void tessellate$onSectionChange(Entity entity, CallbackInfo ci) {
        LevelRegionIndex index = tessellate$index(entity);
        if (index != null) {
            index.onEntitySectionChange(entity);
        }
    }

    private static LevelRegionIndex tessellate$index(Entity entity) {
        return entity.level() instanceof ServerLevel serverLevel
            ? RegionTracker.index(serverLevel)
            : null;
    }
}
