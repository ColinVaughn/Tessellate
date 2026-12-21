package org.texboobcat.tessellate.region;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.Nullable;
import org.texboobcat.tessellate.guard.RegionThreadContext;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Splits the block half of an explosion on a region worker by owner: the blocks of this worker's
 * region (and of chunks no region owns, as vanilla writes those at the ticking edge) break on the
 * worker as usual; the blocks another region owns break on the main thread after the regions
 * finish. Explosions near a region's edge rarely reach another region, but mods can widen them:
 * Sable adds the blocks of any sub-level the blast touches, and those sit in plot chunks with a
 * region of their own.
 */
public final class CrossRegionExplosions {

    private CrossRegionExplosions() {
    }

    /** The blocks of an explosion split by where they may break, each in its original order. */
    public record Split(List<BlockPos> here, List<BlockPos> elsewhere) {
    }

    /**
     * Null if every block in {@code toBlow} may break on this thread: off a worker, with no region
     * binding, or with none in another region. Otherwise the split.
     */
    @Nullable
    public static Split split(ServerLevel level, List<BlockPos> toBlow) {
        if (toBlow.isEmpty() || !RegionWorkers.isWorkerThread()) {
            return null;
        }
        RegionThreadContext.Binding binding = RegionThreadContext.currentBinding();
        LevelRegionIndex index = RegionTracker.index(level);
        if (binding == null || index == null) {
            return null;
        }
        return split(toBlow, chunk -> {
            Region owner = index.regionizer().regionForChunkLong(chunk);
            return owner != null && (!binding.levelKey().equals(index.levelKey())
                || owner.id() != binding.region().id());
        });
    }

    /** Owner lookup by chunk key: true if another region owns the chunk. */
    @FunctionalInterface
    interface ForeignChunks {
        boolean foreign(long chunk);
    }

    // Asks once per run of blocks in the same chunk.
    @Nullable
    static Split split(List<BlockPos> toBlow, ForeignChunks chunks) {
        List<BlockPos> here = null;
        List<BlockPos> elsewhere = null;
        long checked = Long.MIN_VALUE;
        boolean foreign = false;
        for (int i = 0; i < toBlow.size(); i++) {
            BlockPos pos = toBlow.get(i);
            long chunk = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk != checked) {
                checked = chunk;
                foreign = chunks.foreign(chunk);
            }
            if (foreign && elsewhere == null) {
                // The first foreign block: everything before it stays here.
                here = new ArrayList<>(toBlow.subList(0, i));
                elsewhere = new ArrayList<>();
            }
            if (elsewhere != null) {
                (foreign ? elsewhere : here).add(pos);
            }
        }
        return elsewhere == null ? null : new Split(here, elsewhere);
    }

    /** Queues {@code finalize} to break a copy of {@code blocks} on the main thread. */
    public static void deferElsewhere(List<BlockPos> blocks, Consumer<List<BlockPos>> finalize) {
        List<BlockPos> copy = List.copyOf(blocks);
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
            () -> finalize.accept(copy));
    }
}
