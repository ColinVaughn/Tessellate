package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureCheck;
import net.minecraft.world.level.levelgen.structure.StructureCheckResult;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.RegionWorkers;
import org.texboobcat.tessellate.region.StructureClaims;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.locks.ReentrantLock;

// Regions look for structures, for a map or a dolphin, while the main thread adds those of new
// chunks. A search checks thousands of chunks and may read them from disk, so the main thread
// leaves what it adds to a running check rather than wait for it.
@Mixin(StructureCheck.class)
public abstract class StructureCheckMixin implements StructureClaims {

    @Unique
    private record Claim(long start, Structure structure) {
    }

    @Unique
    private final Set<Claim> tessellate$claims = ConcurrentHashMap.newKeySet();

    @Unique
    private final ReentrantLock tessellate$lock = new ReentrantLock();

    @Unique
    private final Queue<Runnable> tessellate$changes = new ConcurrentLinkedQueue<>();

    // The count in the structure's chunk comes later for a chunk that is not loaded.
    @Override
    public boolean tessellate$claim(ChunkPos start, Structure structure) {
        return this.tessellate$claims.add(new Claim(start.toLong(), structure));
    }

    @WrapMethod(method = "checkStart")
    private StructureCheckResult tessellate$lockCheck(ChunkPos pos, Structure structure,
                                                      StructurePlacement placement,
                                                      boolean skipKnown,
                                                      Operation<StructureCheckResult> original) {
        this.tessellate$lock.lock();
        try {
            this.tessellate$applyChanges();
            return original.call(pos, structure, placement, skipKnown);
        } finally {
            this.tessellate$lock.unlock();
        }
    }

    // Vanilla loads a chunk that it cannot read or that is too old, which a worker cannot. Nothing is
    // known about it then, so do not send anyone there.
    @ModifyReturnValue(method = "tryLoadFromStorage", at = @At("RETURN"))
    private StructureCheckResult tessellate$passOverUnreadable(
        @Nullable StructureCheckResult result) {
        return result == StructureCheckResult.CHUNK_LOAD_NEEDED && RegionWorkers.isWorkerThread()
            ? StructureCheckResult.START_NOT_PRESENT
            : result;
    }

    @WrapMethod(method = "onStructureLoad")
    private void tessellate$queueLoad(ChunkPos pos, Map<Structure, StructureStart> starts,
                                      Operation<Void> original) {
        this.tessellate$change(() -> original.call(pos, starts));
    }

    @WrapMethod(method = "incrementReference")
    private void tessellate$queueReference(ChunkPos pos, Structure structure,
                                           Operation<Void> original) {
        this.tessellate$change(() -> original.call(pos, structure));
    }

    @Unique
    private void tessellate$change(Runnable change) {
        this.tessellate$changes.add(change);
        if (this.tessellate$lock.tryLock()) {
            try {
                this.tessellate$applyChanges();
            } finally {
                this.tessellate$lock.unlock();
            }
        }
    }

    // Under the lock.
    @Unique
    private void tessellate$applyChanges() {
        Runnable change;
        while ((change = this.tessellate$changes.poll()) != null) {
            change.run();
        }
    }
}
