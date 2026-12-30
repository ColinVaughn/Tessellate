package org.texboobcat.tessellate.mixin;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.server.level.ChunkMap;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;
import org.texboobcat.tessellate.region.MainThreadCalls;
import org.texboobcat.tessellate.region.TickingChunkSet;
import org.texboobcat.tessellate.region.TrackedEntityMap;

import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

// Tells the regionizer about entity-ticking changes as they happen, because a full rescan every
// tick takes 7 to 15 ms with 5,000 to 10,000 loaded chunks. Promotions and demotions both come
// through onFullChunkStatusChange, on the main thread. A periodic rescan still checks for missed
// ones.
@Mixin(ChunkMap.class)
public abstract class ChunkMapMixin implements TrackedEntityMap.Access, TickingChunkSet.Access {

    @Shadow
    @Final
    ServerLevel level;

    @Shadow
    @Final
    @Mutable
    private Int2ObjectMap<?> entityMap;

    @Unique
    private TrackedEntityMap tessellate$tracked;

    @Unique
    private final TickingChunkSet tessellate$ticking = new TickingChunkSet();

    @Override
    public TickingChunkSet tessellate$tickingChunks() {
        return this.tessellate$ticking;
    }

    // Regions send the events of their entities through it; see TrackedEntityMixin.
    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$shareTrackedEntities(CallbackInfo ci) {
        this.tessellate$tracked = new TrackedEntityMap(this.level);
        this.entityMap = this.tessellate$tracked;
    }

    @Override
    public TrackedEntityMap tessellate$trackedEntities() {
        return this.tessellate$tracked;
    }

    @Inject(method = "onFullChunkStatusChange", at = @At("HEAD"))
    private void tessellate$trackEntityTicking(ChunkPos chunkPos, FullChunkStatus status, CallbackInfo ci) {
        RegionTracker.onChunkStatusChange(
            this.level, chunkPos.toLong(), status.isOrAfter(FullChunkStatus.ENTITY_TICKING));
        // C2ME's chunk loading calls this but not prepareTickingChunk.
        if (status.isOrAfter(FullChunkStatus.BLOCK_TICKING)) {
            this.tessellate$ticking.changed(chunkPos.toLong(), true);
        } else if (!tessellate$usesTickingChunks()) {
            // Without regional chunk ticking, nothing else removes it.
            this.tessellate$ticking.changed(chunkPos.toLong(), false);
        }
    }

    @Unique
    private boolean tessellate$usesTickingChunks() {
        LevelRegionIndex index = RegionTracker.index(this.level);
        return index != null && index.usesFullRegionTick();
    }

    // Vanilla calls onFullChunkStatusChange too late: a chunk that is also about to tick entities
    // is not reported until it does.
    @Inject(method = "prepareTickingChunk", at = @At("RETURN"))
    private void tessellate$noteTickingChunk(ChunkHolder holder,
            CallbackInfoReturnable<CompletableFuture<ChunkResult<LevelChunk>>> cir) {
        long pos = holder.getPos().toLong();
        cir.getReturnValue().thenAccept(chunk -> {
            if (chunk.isSuccess()) {
                this.tessellate$ticking.changed(pos, true);
            }
        });
    }

    @WrapMethod(method = "processUnloads")
    private void tessellate$holdMainThreadCalls(BooleanSupplier hasMoreTime,
                                              Operation<Void> original) {
        boolean held = MainThreadCalls.beginUnloads();
        try {
            original.call(hasMoreTime);
        } finally {
            MainThreadCalls.endUnloads(held);
        }
    }

    // From here on, nothing finds the chunk any more. In the middle of a tick of its region, what
    // the tick still did to it would be lost. Vanilla tries again later if something still uses it.
    @WrapOperation(method = "processUnloads", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/level/ChunkHolder;getGenerationRefCount()I"))
    private int tessellate$finishTickFirst(ChunkHolder holder, Operation<Integer> original) {
        int uses = original.call(holder);
        LevelRegionIndex index = uses == 0 ? RegionTracker.index(this.level) : null;
        return index == null || index.finishTicksAround(holder.getPos().toLong()) ? uses : 1;
    }

    // Autosave is opportunistic. If the candidate's region is still finishing an asynchronous
    // tick, retry it later instead of turning autosave into a main-thread wait.
    @Inject(method = "saveChunkIfNeeded", at = @At("HEAD"), cancellable = true)
    private void tessellate$deferBusyAutosave(ChunkHolder holder,
                                            CallbackInfoReturnable<Boolean> cir) {
        if (!Config.asyncRegionLoops || RegionWorkers.isWorkerThread()
            || !RegionWorkers.anyTaskInFlight()) {
            return;
        }
        LevelRegionIndex index = RegionTracker.index(this.level);
        if (index != null && !index.chunkIdle(holder.getPos().toLong())) {
            RegionTracker.recordDeferredAutosave();
            cir.setReturnValue(false);
        }
    }

    // Direct saves include vanilla unload and compatibility fallbacks. Lease only the owning
    // region; ordinary autosave reaches here only after the non-blocking idle check above.
    @Inject(method = "save", at = @At("HEAD"))
    private void tessellate$leaseChunkSave(ChunkAccess chunk,
                                         CallbackInfoReturnable<Boolean> cir) {
        if (!Config.asyncRegionLoops || RegionWorkers.isWorkerThread()) {
            return;
        }
        LevelRegionIndex index = RegionTracker.index(this.level);
        long pos = chunk.getPos().toLong();
        // The autosave comes here for every loaded chunk in every tick. A lease each time would
        // make all regions look as if the main thread could not do without them.
        if (index != null && !index.chunkIdle(pos)) {
            index.leaseChunk(pos);
        }
    }
}
