package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.SectionStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.SharedReadLong2ObjectMap;
import org.texboobcat.tessellate.region.SharedReads;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

// Points of interest, one storage per level. Every region's villagers, bees and raiders search it,
// and a search adds each column it is the first to reach to the level-wide map.
//
// The storage's monitor guards changes to the map, the set of changed sections and the distances to
// villages. Reading the map needs no lock, unless another mod has put in a map of its own.
// A section's own monitor guards its records (see PoiSectionMixin) and is only taken inside the
// storage's or on its own, never around it. No thread waits for a region, and no caller's position
// filter runs, inside either.
//
// Priority: Lithium replaces parts of this class, and its replacements need the lock too.
@Mixin(value = SectionStorage.class, priority = 1500)
public abstract class SectionStorageMixin<R> implements SharedReads {

    @Shadow
    @Final
    @Mutable
    private Long2ObjectMap<Optional<R>> storage;

    @Shadow
    public abstract boolean hasWork();

    @Shadow
    private void readColumn(ChunkPos chunk) {
        throw new AssertionError();
    }

    // Leaves Lithium's own map in place: Lithium relies on it.
    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$shareReads(CallbackInfo ci) {
        if (this.storage.getClass() == Long2ObjectOpenHashMap.class && this.storage.isEmpty()) {
            this.storage = new SharedReadLong2ObjectMap<>();
        }
    }

    @Override
    public boolean tessellate$readsAreShared() {
        return this.storage instanceof SharedReadLong2ObjectMap;
    }

    @WrapOperation(method = "get", at = @At(value = "INVOKE",
        target = "Lit/unimi/dsi/fastutil/longs/Long2ObjectMap;get(J)Ljava/lang/Object;"))
    private Object tessellate$get(Long2ObjectMap<?> map, long section, Operation<Object> original) {
        if (map instanceof SharedReadLong2ObjectMap<?> shared) {
            return shared.get(section);
        }
        synchronized (this) {
            return original.call(map, section);
        }
    }

    @WrapOperation(method = "getOrLoad", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/chunk/storage/SectionStorage;"
            + "readColumn(Lnet/minecraft/world/level/ChunkPos;)V"))
    private void tessellate$readColumn(SectionStorage<R> self, ChunkPos chunk,
                                       Operation<Void> original,
                                       @Local(argsOnly = true) long section) {
        synchronized (this) {
            if (this.storage.get(section) == null) {
                original.call(self, chunk);
            }
        }
    }

    // The chunk can unload between loading the column and reading it.
    @WrapOperation(method = "getOrLoad", at = @At(value = "INVOKE", ordinal = 1,
        target = "Lnet/minecraft/world/level/chunk/storage/SectionStorage;"
            + "get(J)Ljava/util/Optional;"))
    private Optional<R> tessellate$getLoaded(SectionStorage<R> self, long section,
                                             Operation<Optional<R>> original) {
        Optional<R> loaded = original.call(self, section);
        if (loaded != null) {
            return loaded;
        }
        synchronized (this) {
            this.readColumn(SectionPos.of(section).chunk());
            return original.call(self, section);
        }
    }

    // Only exists on NeoForge.
    @WrapMethod(method = "remove(J)V", require = 0, remap = false)
    private void tessellate$remove(long section, Operation<Void> original) {
        synchronized (this) {
            original.call(section);
        }
    }

    @WrapMethod(method = "getOrCreate")
    private R tessellate$getOrCreate(long section, Operation<R> original) {
        synchronized (this) {
            return original.call(section);
        }
    }

    // Lets the regions in between two columns: a save can write many.
    @WrapMethod(method = "tick")
    private void tessellate$writeColumns(BooleanSupplier hasTime, Operation<Void> original) {
        while (this.hasWork() && hasTime.getAsBoolean()) {
            boolean[] written = new boolean[1];
            BooleanSupplier once = () -> !written[0] && (written[0] = true);
            synchronized (this) {
                original.call(once);
            }
        }
    }

    @WrapMethod(method = "flush")
    private void tessellate$flush(ChunkPos chunk, Operation<Void> original) {
        synchronized (this) {
            original.call(chunk);
        }
    }

    @WrapMethod(method = "lithium$getWithinChunkColumn", require = 0, remap = false)
    private Stream<R> tessellate$lithiumColumnStream(int chunkX, int chunkZ,
                                                     Operation<Stream<R>> original) {
        synchronized (this) {
            return original.call(chunkX, chunkZ);
        }
    }

    // Lithium's own reads the map while the caller iterates.
    @WrapMethod(method = "lithium$getInChunkColumn", require = 0, remap = false)
    private Iterable<R> tessellate$lithiumColumn(int chunkX, int chunkZ,
                                                 Operation<Iterable<R>> original) {
        synchronized (this) {
            var sections = original.call(chunkX, chunkZ).iterator();
            if (!sections.hasNext()) {
                return List.of();
            }
            List<R> column = new ArrayList<>();
            sections.forEachRemaining(column::add);
            return column;
        }
    }
}
