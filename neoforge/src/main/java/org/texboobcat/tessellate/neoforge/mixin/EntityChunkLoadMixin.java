package org.texboobcat.tessellate.neoforge.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.RegionWorkers;

// NeoForge loads the chunk an entity moves into, and ignores the result. A worker cannot load it, so
// the main thread does once the region is idle. Fast entities reach unloaded chunks, and so do those
// on a Sable sub-level that is teleported.
@Mixin(Entity.class)
public abstract class EntityChunkLoadMixin {

    @WrapOperation(method = "setPosRaw", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/Level;getChunk(II)Lnet/minecraft/world/level/chunk/LevelChunk;"))
    private LevelChunk tessellate$loadOnMainThread(Level level, int x, int z,
                                                   Operation<LevelChunk> original) {
        if (!RegionWorkers.isWorkerThread()) {
            return original.call(level, x, z);
        }
        if (level.getChunk(x, z, ChunkStatus.FULL, false) == null) {
            DeferredMainThreadWork.defer(() -> level.getChunk(x, z));
        }
        return null;
    }
}
