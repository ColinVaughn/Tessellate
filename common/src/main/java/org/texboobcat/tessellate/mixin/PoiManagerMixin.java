package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.SharedReadLong2ObjectMap;
import org.texboobcat.tessellate.region.SharedReads;

import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Stream;

// See SectionStorageMixin for the locks. What changes a section takes the storage's first, because
// the section then reports the change to the storage.
@Mixin(value = PoiManager.class, priority = 1500)
public abstract class PoiManagerMixin {

    @Unique
    private static final int TESSELLATE$MOST_ANSWERS = 1 << 16;

    @Unique
    private volatile SharedReadLong2ObjectMap<Integer> tessellate$distances =
        new SharedReadLong2ObjectMap<>();

    @Unique
    private void tessellate$forgetDistances() {
        if (!this.tessellate$distances.isEmpty()) {
            this.tessellate$distances = new SharedReadLong2ObjectMap<>();
        }
    }

    // Without shared reads, locks one chunk at a time so that the search's filters run unlocked.
    @WrapMethod(method = "getInChunk")
    private Stream<PoiRecord> tessellate$getInChunk(Predicate<Holder<PoiType>> type, ChunkPos chunk,
                                                    PoiManager.Occupancy occupancy,
                                                    Operation<Stream<PoiRecord>> original) {
        if (((SharedReads) this).tessellate$readsAreShared()) {
            return original.call(type, chunk, occupancy);
        }
        List<PoiRecord> found;
        synchronized (this) {
            found = original.call(type, chunk, occupancy).toList();
        }
        return found.stream();
    }

    @WrapMethod(method = "add")
    private void tessellate$add(BlockPos pos, Holder<PoiType> type, Operation<Void> original) {
        synchronized (this) {
            original.call(pos, type);
        }
    }

    @WrapMethod(method = "remove(Lnet/minecraft/core/BlockPos;)V")
    private void tessellate$remove(BlockPos pos, Operation<Void> original) {
        synchronized (this) {
            original.call(pos);
        }
    }

    @WrapMethod(method = "release")
    private boolean tessellate$release(BlockPos pos, Operation<Boolean> original) {
        synchronized (this) {
            return original.call(pos);
        }
    }

    @WrapMethod(method = "checkConsistencyWithBlocks")
    private void tessellate$checkConsistency(SectionPos pos, LevelChunkSection blocks,
                                             Operation<Void> original) {
        synchronized (this) {
            original.call(pos, blocks);
        }
    }

    @WrapMethod(method = "sectionsToVillage")
    private int tessellate$sectionsToVillage(SectionPos pos, Operation<Integer> original) {
        long section = pos.asLong();
        Integer known = this.tessellate$distances.get(section);
        if (known != null) {
            return known;
        }
        synchronized (this) {
            int distance = original.call(pos);
            if (this.tessellate$distances.size() >= TESSELLATE$MOST_ANSWERS) {
                tessellate$forgetDistances();
            }
            this.tessellate$distances.put(section, (Integer) distance);
            return distance;
        }
    }

    @WrapMethod(method = "setDirty")
    private void tessellate$setDirty(long section, Operation<Void> original) {
        synchronized (this) {
            original.call(section);
            tessellate$forgetDistances();
        }
    }

    @Inject(method = "onSectionLoad", at = @At("RETURN"))
    private void tessellate$forgetOnLoad(long section, CallbackInfo ci) {
        tessellate$forgetDistances();
    }

    @WrapOperation(
        method = "tick",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/entity/ai/village/poi/PoiManager$DistanceTracker;"
                + "runAllUpdates()V"))
    private void tessellate$updateDistances(@Coerce Object distances, Operation<Void> original) {
        synchronized (this) {
            original.call(distances);
        }
    }
}
