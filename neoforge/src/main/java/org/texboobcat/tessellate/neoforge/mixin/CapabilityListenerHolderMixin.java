package org.texboobcat.tessellate.neoforge.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import it.unimi.dsi.fastutil.longs.Long2ReferenceMap;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.capabilities.CapabilityListenerHolder;
import net.neoforged.neoforge.capabilities.ICapabilityInvalidationListener;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

// Each level's capability listener holder is a plain fastutil map of plain sets. Region workers
// invalidate it whenever a block entity is placed or removed (every piston move), mods register
// BlockCapabilityCache listeners from their ticks, and the main thread cleans it every tick.
// Concurrently that corrupts the map and loses listeners, leaving stale capability caches.
//
// Invalidation does not run listeners under the lock. They are mod code: one that touched the
// world from the main thread would wait for a region whose worker was waiting for this lock.
// The sets are snapshotted under the lock, listeners run outside it, and the references they
// release are removed under it again, as NeoForge's removeIf would have.
@Mixin(CapabilityListenerHolder.class)
public abstract class CapabilityListenerHolderMixin {

    // The value sets hold NeoForge's private ListenerReference, a WeakReference subclass whose
    // equals is identity of the listener, so a snapshotted reference removes exactly itself.
    @Shadow
    @Final
    private Long2ReferenceMap<Long2ReferenceMap<Set<WeakReference<ICapabilityInvalidationListener>>>>
        byChunkThenBlock;

    @Unique
    private final Object tessellate$lock = new Object();

    @WrapMethod(method = "addListener")
    private void tessellate$lockAdd(BlockPos pos, ICapabilityInvalidationListener listener,
                                   Operation<Void> original) {
        synchronized (this.tessellate$lock) {
            original.call(pos, listener);
        }
    }

    @WrapMethod(method = "invalidatePos")
    private void tessellate$invalidatePos(BlockPos pos, Operation<Void> original) {
        List<Set<WeakReference<ICapabilityInvalidationListener>>> sets = new ArrayList<>(1);
        synchronized (this.tessellate$lock) {
            var chunk = this.byChunkThenBlock.get(ChunkPos.asLong(pos));
            var set = chunk == null ? null : chunk.get(pos.asLong());
            if (set != null) {
                sets.add(set);
            }
        }
        tessellate$invalidate(sets);
    }

    @WrapMethod(method = "invalidateChunk")
    private void tessellate$invalidateChunk(ChunkPos pos, Operation<Void> original) {
        List<Set<WeakReference<ICapabilityInvalidationListener>>> sets;
        synchronized (this.tessellate$lock) {
            var chunk = this.byChunkThenBlock.get(pos.toLong());
            if (chunk == null) {
                return;
            }
            sets = new ArrayList<>(chunk.values());
        }
        tessellate$invalidate(sets);
    }

    @WrapMethod(method = "clean")
    private void tessellate$lockClean(Operation<Void> original) {
        synchronized (this.tessellate$lock) {
            original.call();
        }
    }

    @Unique
    private void tessellate$invalidate(
            List<Set<WeakReference<ICapabilityInvalidationListener>>> sets) {
        for (var set : sets) {
            List<WeakReference<ICapabilityInvalidationListener>> refs;
            synchronized (this.tessellate$lock) {
                refs = new ArrayList<>(set);
            }
            List<WeakReference<ICapabilityInvalidationListener>> released = new ArrayList<>();
            for (var ref : refs) {
                ICapabilityInvalidationListener listener = ref.get();
                if (listener == null || !listener.onInvalidate()) {
                    released.add(ref);
                }
            }
            if (!released.isEmpty()) {
                synchronized (this.tessellate$lock) {
                    released.forEach(set::remove);
                }
            }
        }
    }
}
