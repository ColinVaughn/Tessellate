package org.texboobcat.tessellate.mixin;

import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.entity.EntityAccess;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;

// A main-thread move or removal (a disconnect, a teleport command, a clear-lag mod) edits the
// entity's section while an async region may be iterating it, so it first waits for the regions
// owning the old and new sections.
@Mixin(targets = "net.minecraft.world.level.entity.PersistentEntitySectionManager$Callback")
public abstract class EntitySectionCallbackMixin {

    @Shadow
    @Final
    private EntityAccess entity;

    @Shadow
    private long currentSectionKey;

    @Inject(method = {"onMove", "onRemove"}, at = @At("HEAD"))
    private void tessellate$leaseSections(CallbackInfo ci) {
        if (!Config.asyncRegionLoops || RegionWorkers.isWorkerThread()
            || !(this.entity instanceof Entity moving)
            || !(moving.level() instanceof ServerLevel level)) {
            return;
        }
        LevelRegionIndex index = RegionTracker.index(level);
        if (index == null) {
            return;
        }
        long from = ChunkPos.asLong(SectionPos.x(this.currentSectionKey),
            SectionPos.z(this.currentSectionKey));
        index.leaseChunk(from);
        long to = moving.chunkPosition().toLong();
        if (to != from) {
            index.leaseChunk(to);
        }
    }
}
