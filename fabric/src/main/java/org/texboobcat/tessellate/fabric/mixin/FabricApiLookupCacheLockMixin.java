package org.texboobcat.tessellate.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.fabricmc.fabric.impl.lookup.block.BlockApiCacheImpl;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

// Fabric's block API lookup keeps one plain HashMap of caches per level. Region workers reach it
// concurrently: every block entity a worker places or removes fires BLOCK_ENTITY_LOAD/UNLOAD into
// fabric_invalidateCache, and mods create caches from their ticks. Invalidation only clears the
// cache's fields, so holding a lock around it cannot wait on anything else.
//
// Both methods are added to ServerLevel by Fabric's own mixin, hence the later priority.
@Mixin(value = ServerLevel.class, priority = 1500)
public abstract class FabricApiLookupCacheLockMixin {

    @Unique
    private final Object tessellate$apiLookupLock = new Object();

    @WrapMethod(method = "fabric_registerCache", require = 0)
    private void tessellate$lockRegister(BlockPos pos, BlockApiCacheImpl<?, ?> cache,
                                        Operation<Void> original) {
        synchronized (this.tessellate$apiLookupLock) {
            original.call(pos, cache);
        }
    }

    @WrapMethod(method = "fabric_invalidateCache", require = 0)
    private void tessellate$lockInvalidate(BlockPos pos, Operation<Void> original) {
        synchronized (this.tessellate$apiLookupLock) {
            original.call(pos);
        }
    }
}
