package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

// Saved data is cached in a plain HashMap that get() fills on a miss. Region workers reach it
// (map data from item frames and explorer-map trades and loot, mods' own data from their block
// entity ticks) while the main thread loads it. A lost race caches two instances of one
// SavedData, and whichever side's changes were made on the other is gone at the next save.
//
// A miss runs the mod's constructor or loader under the lock. Those normally only build data
// from NBT; one that touched region-owned blocks from the main thread could wait on a region
// while a worker waits here. save() only runs inside saveAllChunks, after every region is
// quiesced, so its file writes cannot stall a worker.
@Mixin(DimensionDataStorage.class)
public abstract class DimensionDataStorageMixin {

    @Unique
    private final Object tessellate$lock = new Object();

    @WrapMethod(method = "computeIfAbsent")
    private <T extends SavedData> T tessellate$lockComputeIfAbsent(SavedData.Factory<T> factory,
                                                                 String name,
                                                                 Operation<T> original) {
        synchronized (this.tessellate$lock) {
            return original.call(factory, name);
        }
    }

    @WrapMethod(method = "get")
    private <T extends SavedData> T tessellate$lockGet(SavedData.Factory<T> factory, String name,
                                                     Operation<T> original) {
        synchronized (this.tessellate$lock) {
            return original.call(factory, name);
        }
    }

    @WrapMethod(method = "set")
    private void tessellate$lockSet(String name, SavedData data, Operation<Void> original) {
        synchronized (this.tessellate$lock) {
            original.call(name, data);
        }
    }

    @WrapMethod(method = "save")
    private void tessellate$lockSave(Operation<Void> original) {
        synchronized (this.tessellate$lock) {
            original.call();
        }
    }
}
