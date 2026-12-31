package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.ModifyReceiver;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.longs.Long2ByteMap;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import net.minecraft.server.level.TickingTracker;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.RegionWorkers;

// Workers check ticking range constantly, and in async mode they can do so while the main thread's
// distance-manager update rehashes the level map, so they read a copy published after each update
// instead. setLevel, the only writer of chunks, is reached only through runAllUpdates
// on the main thread, so republishing after it keeps workers on a complete, current copy.
@Mixin(TickingTracker.class)
public abstract class TickingTrackerMixin {

    @Shadow
    @Final
    protected Long2ByteMap chunks;

    // Null outside async mode: barrier ticks never overlap a distance-manager update, so workers
    // may read the live map and no copy is made.
    @Unique
    private volatile Long2ByteOpenHashMap tessellate$published;

    @WrapOperation(method = "runAllUpdates", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/level/TickingTracker;runUpdates(I)I"))
    private int tessellate$publishAfterUpdate(TickingTracker self, int maxSteps,
                                            Operation<Integer> original) {
        int remaining = original.call(self, maxSteps);
        if (!Config.regionsEnabled || !Config.asyncRegionLoops) {
            this.tessellate$published = null;
        } else if (remaining != maxSteps || this.tessellate$published == null) {
            // Copy only when the update processed something; most ticks change no ticket.
            Long2ByteOpenHashMap copy = new Long2ByteOpenHashMap(this.chunks);
            copy.defaultReturnValue(this.chunks.defaultReturnValue());
            this.tessellate$published = copy;
        }
        return remaining;
    }

    @ModifyReceiver(method = "getLevel(J)I", at = @At(value = "INVOKE",
        target = "Lit/unimi/dsi/fastutil/longs/Long2ByteMap;get(J)B", remap = false))
    private Long2ByteMap tessellate$readPublished(Long2ByteMap live, long chunkPos) {
        Long2ByteOpenHashMap published = this.tessellate$published;
        return published != null && RegionWorkers.isWorkerThread() ? published : live;
    }
}
