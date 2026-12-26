package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.datafixers.util.Pair;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureCheckResult;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.mixin.accessor.StructureManagerAccessor;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionWorkers;
import org.texboobcat.tessellate.region.StructureClaims;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

// Cartographers, dolphins and the loot tables of treasure maps look for structures far away. Once
// one is found to generate in a chunk, vanilla loads the chunk to see it, which a worker cannot do.
// It takes the structure to be there, and the main thread then loads the chunk and counts the map.
@Mixin(ChunkGenerator.class)
public abstract class ChunkGeneratorMixin {

    @Inject(method = "getStructureGeneratingAt", at = @At("HEAD"), cancellable = true)
    private static void tessellate$findWithoutTheChunk(
        Set<Holder<Structure>> structures, LevelReader level, StructureManager manager,
        boolean skipKnown, StructurePlacement placement, ChunkPos pos,
        CallbackInfoReturnable<Pair<BlockPos, Holder<Structure>>> cir) {
        if (!RegionWorkers.isWorkerThread() || !(level instanceof ServerLevel serverLevel)
            || level.getChunk(pos.x, pos.z, ChunkStatus.STRUCTURE_STARTS, false) != null) {
            return;
        }
        Pair<BlockPos, Holder<Structure>> found = null;
        for (Holder<Structure> structure : structures) {
            StructureCheckResult result =
                manager.checkStructurePresence(pos, structure.value(), placement, skipKnown);
            boolean isThere = result == StructureCheckResult.START_PRESENT
                || result == StructureCheckResult.CHUNK_LOAD_NEEDED
                    && tessellate$generates(serverLevel, manager, structure, placement, pos);
            if (isThere && (!skipKnown
                || tessellate$takeReference(serverLevel, manager, structure.value(), pos))) {
                found = Pair.of(placement.getLocatePos(pos), structure);
                break;
            }
        }
        cir.setReturnValue(found);
    }

    @Unique
    private static boolean tessellate$takeReference(ServerLevel level, StructureManager manager,
                                                    Structure structure, ChunkPos pos) {
        if (!tessellate$claims(manager).tessellate$claim(pos, structure)) {
            return false;
        }
        // Not deferred, or the next search would find the same structure again.
        ((StructureManagerAccessor) manager).tessellate$structureCheck()
            .incrementReference(pos, structure);
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
            () -> tessellate$countReference(level, structure, pos));
        return true;
    }

    // For a loaded chunk, on any thread: two regions could both find it without a map.
    @ModifyExpressionValue(method = "tryAddReference", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/levelgen/structure/StructureStart;canBeReferenced()Z"))
    private static boolean tessellate$claimOnce(boolean canBeReferenced,
                                                @Local(argsOnly = true) StructureManager manager,
                                                @Local(argsOnly = true) StructureStart start) {
        return canBeReferenced && tessellate$claims(manager)
            .tessellate$claim(start.getChunkPos(), start.getStructure());
    }

    @Unique
    private static StructureClaims tessellate$claims(StructureManager manager) {
        return (StructureClaims) ((StructureManagerAccessor) manager).tessellate$structureCheck();
    }

    // Several structures can share the places where they may generate, as fortresses and bastions
    // do. Then the first one in this order that can generate there does; see createStructures.
    @Unique
    private static boolean tessellate$generates(ServerLevel level, StructureManager manager,
                                                Holder<Structure> structure,
                                                StructurePlacement placement, ChunkPos pos) {
        ChunkGeneratorStructureState state = level.getChunkSource().getGeneratorState();
        // The check so far leaves out that some keep away from others, as outposts do from villages.
        if (!placement.isStructureChunk(state, pos.x, pos.z)) {
            return false;
        }
        for (Holder<StructureSet> set : state.possibleStructureSets()) {
            List<StructureSet.StructureSelectionEntry> sharing = set.value().structures();
            if (set.value().placement() == placement && sharing.size() > 1
                && sharing.stream().anyMatch(entry -> entry.structure().equals(structure))) {
                return tessellate$isPicked(state, manager, structure, sharing, placement, pos);
            }
        }
        return true;
    }

    @Unique
    private static boolean tessellate$isPicked(ChunkGeneratorStructureState state,
                                               StructureManager manager,
                                               Holder<Structure> structure,
                                               List<StructureSet.StructureSelectionEntry> sharing,
                                               StructurePlacement placement, ChunkPos pos) {
        List<StructureSet.StructureSelectionEntry> left = new ArrayList<>(sharing);
        WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(0L));
        random.setLargeFeatureSeed(state.getLevelSeed(), pos.x, pos.z);
        int total = left.stream().mapToInt(StructureSet.StructureSelectionEntry::weight).sum();
        while (!left.isEmpty()) {
            int at = random.nextInt(total);
            int picked = 0;
            while ((at -= left.get(picked).weight()) >= 0) {
                picked++;
            }
            StructureSet.StructureSelectionEntry entry = left.remove(picked);
            if (entry.structure().equals(structure)) {
                return true;
            }
            if (manager.checkStructurePresence(pos, entry.structure().value(), placement,
                false) != StructureCheckResult.START_NOT_PRESENT) {
                return false;
            }
            total -= entry.weight();
        }
        return true;
    }

    @Unique
    private static void tessellate$countReference(ServerLevel level, Structure structure,
                                                  ChunkPos pos) {
        ChunkAccess chunk = level.getChunk(pos.x, pos.z, ChunkStatus.STRUCTURE_STARTS);
        StructureManager manager = level.structureManager();
        StructureStart start = manager.getStartForStructure(SectionPos.bottomOf(chunk), structure,
            chunk);
        if (start != null && start.isValid() && start.canBeReferenced()) {
            manager.addReference(start);
        }
    }
}
