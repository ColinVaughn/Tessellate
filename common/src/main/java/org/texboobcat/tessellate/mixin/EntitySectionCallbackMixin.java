package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.entity.EntityAccess;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.RegionSectionPos;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;
import org.texboobcat.tessellate.region.SectionLeases;

// A main-thread move or removal (a disconnect, a teleport command, a clear-lag mod) edits the
// entity's section while an async region may be iterating it, so it first waits for the regions
// that can reach the old and new sections. In a buffer cell, which nobody owns, those are the
// regions beside it.
//
// A worker may only edit sections in and beside its region. An entity can still get further in one
// tick, such as on a ship that jumps, so the main thread then does the edit for the worker.
@Mixin(targets = "net.minecraft.world.level.entity.PersistentEntitySectionManager$Callback")
public abstract class EntitySectionCallbackMixin {

    @Shadow
    @Final
    private EntityAccess entity;

    @Shadow
    private long currentSectionKey;

    // Whether the entity has left the level, which can happen while a worker waits to move it. The
    // entity's own callback does not tell: mods such as Architectury put one of theirs around it.
    @Unique
    private boolean tessellate$removed;

    @WrapMethod(method = "onMove")
    private void tessellate$moveOnMainThread(Operation<Void> original) {
        if (RegionWorkers.isWorkerThread()) {
            long target = SectionPos.asLong(this.entity.blockPosition());
            if (target != this.currentSectionKey
                && (tessellate$editOnMainThread(target, original) || this.tessellate$removed)) {
                return;
            }
        }
        original.call();
    }

    @WrapMethod(method = "onRemove")
    private void tessellate$removeOnMainThread(Entity.RemovalReason reason,
                                               Operation<Void> original) {
        if (!RegionWorkers.isWorkerThread() || !tessellate$editOnMainThread(
                this.currentSectionKey, args -> original.call(reason)) && !this.tessellate$removed) {
            original.call(reason);
        }
    }

    @Unique
    private boolean tessellate$editOnMainThread(long target, Operation<Void> edit) {
        LevelRegionIndex index = this.entity instanceof Entity moving
            && moving.level() instanceof ServerLevel level ? RegionTracker.index(level) : null;
        return index != null && SectionLeases.editOnMainThread(index,
            tessellate$cellOf(index, this.currentSectionKey), tessellate$cellOf(index, target),
            () -> {
                // Something else may have removed the entity while the worker waited.
                if (!this.tessellate$removed) {
                    edit.call();
                }
            });
    }

    @Inject(method = "onRemove", at = @At("RETURN"))
    private void tessellate$noteRemoval(CallbackInfo ci) {
        this.tessellate$removed = true;
    }

    // Called for every change of position, most of which stay in one section and edit none. Those
    // wait for the region ticking the entity, and not for others in reach.
    @Inject(method = "onMove", at = @At("HEAD"))
    private void tessellate$leaseMove(CallbackInfo ci) {
        LevelRegionIndex index = tessellate$indexToLease();
        if (index == null) {
            return;
        }
        long target = SectionPos.asLong(this.entity.blockPosition());
        if (target == this.currentSectionKey) {
            index.leaseChunk(tessellate$chunkOf(target));
            return;
        }
        tessellate$leaseSection(index, this.currentSectionKey);
        tessellate$leaseSection(index, target);
    }

    @Inject(method = "onRemove", at = @At("HEAD"))
    private void tessellate$leaseRemoval(CallbackInfo ci) {
        LevelRegionIndex index = tessellate$indexToLease();
        if (index != null) {
            tessellate$leaseSection(index, this.currentSectionKey);
        }
    }

    // Null if no region can be running.
    @Unique
    private LevelRegionIndex tessellate$indexToLease() {
        if (!Config.asyncRegionLoops || RegionWorkers.isWorkerThread()
            || !RegionWorkers.anyTaskInFlight()
            || !(this.entity instanceof Entity moving)
            || !(moving.level() instanceof ServerLevel level)) {
            return null;
        }
        return RegionTracker.index(level);
    }

    @Unique
    private static void tessellate$leaseSection(LevelRegionIndex index, long section) {
        SectionLeases.leaseWithinReach(index, tessellate$cellOf(index, section));
    }

    @Unique
    private static long tessellate$cellOf(LevelRegionIndex index, long section) {
        return RegionSectionPos.fromChunkLong(tessellate$chunkOf(section),
            index.regionizer().sectionShift());
    }

    @Unique
    private static long tessellate$chunkOf(long section) {
        return ChunkPos.asLong(SectionPos.x(section), SectionPos.z(section));
    }
}
