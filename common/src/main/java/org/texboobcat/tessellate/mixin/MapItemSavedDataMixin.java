package org.texboobcat.tessellate.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionWorkers;

// A map's decorations are a plain LinkedHashMap that the main thread iterates for every holder
// and framed copy (player ticks, the entity tracker's map updates). An item frame broken on a
// region worker removes its marker from it, which can throw ConcurrentModificationException in
// the tracker, and two frames of one map in different regions race each other. The removal
// moves to the main thread with every other access.
@Mixin(MapItemSavedData.class)
public abstract class MapItemSavedDataMixin {

    @Inject(method = "removedFromFrame", at = @At("HEAD"), cancellable = true)
    private void tessellate$deferFrameRemoval(BlockPos pos, int entityId, CallbackInfo ci) {
        if (!RegionWorkers.isWorkerThread()) {
            return;
        }
        MapItemSavedData self = (MapItemSavedData) (Object) this;
        BlockPos immutable = pos.immutable();
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.ENTITY_LIFECYCLE,
            () -> self.removedFromFrame(immutable, entityId));
        ci.cancel();
    }
}
