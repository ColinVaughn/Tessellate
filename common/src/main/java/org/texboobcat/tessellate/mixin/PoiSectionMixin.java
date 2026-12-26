package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiSection;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import org.spongepowered.asm.mixin.Mixin;

import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Stream;

// A region's worker searches the records while the main thread adds and removes some: vanilla does
// that for every block change, whichever thread made it. See SectionStorageMixin for the locks.
@Mixin(value = PoiSection.class, priority = 1500)
public abstract class PoiSectionMixin {

    @WrapMethod(method = "getRecords")
    private Stream<PoiRecord> tessellate$getRecords(Predicate<Holder<PoiType>> type,
                                                    PoiManager.Occupancy occupancy,
                                                    Operation<Stream<PoiRecord>> original) {
        List<PoiRecord> found;
        synchronized (this) {
            found = original.call(type, occupancy).toList();
        }
        return found.stream();
    }

    @WrapMethod(method = "add(Lnet/minecraft/world/entity/ai/village/poi/PoiRecord;)Z")
    private boolean tessellate$add(PoiRecord poi, Operation<Boolean> original) {
        synchronized (this) {
            return original.call(poi);
        }
    }

    @WrapMethod(method = "remove")
    private void tessellate$remove(BlockPos pos, Operation<Void> original) {
        synchronized (this) {
            original.call(pos);
        }
    }

    @WrapMethod(method = "refresh")
    private void tessellate$refresh(Consumer<BiConsumer<BlockPos, Holder<PoiType>>> source,
                                    Operation<Void> original) {
        synchronized (this) {
            original.call(source);
        }
    }

    @WrapMethod(method = "getPoiRecord")
    private Optional<PoiRecord> tessellate$getPoiRecord(BlockPos pos,
                                                        Operation<Optional<PoiRecord>> original) {
        synchronized (this) {
            return original.call(pos);
        }
    }

    // Lithium's searches read the records with this. What it gives them to only collects them.
    @WrapMethod(method = "lithium$collectMatchingPoints", require = 0, remap = false)
    private void tessellate$lithiumCollect(Predicate<Holder<PoiType>> type,
                                           PoiManager.Occupancy occupancy,
                                           Consumer<PoiRecord> found, Operation<Void> original) {
        synchronized (this) {
            original.call(type, occupancy, found);
        }
    }
}
