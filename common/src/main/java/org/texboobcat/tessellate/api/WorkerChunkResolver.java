package org.texboobcat.tessellate.api;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import javax.annotation.Nullable;

/**
 * Supplies chunks that a mod keeps outside the vanilla chunk map, such as the plot chunks of a
 * sub-level or ship mod, to region workers.
 *
 * <p>A region worker cannot load a chunk: that needs the main thread, which is waiting for the
 * worker. When a worker asks for a chunk that the chunk map does not have loaded, Tessellate asks
 * each registered resolver before falling back to serial ticking. Register with
 * {@link TessellateApi#registerWorkerChunkResolver(WorkerChunkResolver)}.
 */
@FunctionalInterface
public interface WorkerChunkResolver {

    /**
     * Returns the chunk at the given chunk coordinates if this mod owns that position, or null to
     * leave it to the next resolver. Where this mod owns a position that has no chunk, it may
     * return an {@link net.minecraft.world.level.chunk.EmptyLevelChunk}: {@code getChunk} then
     * returns it, and {@code getChunkNow} returns null, as on the main thread.
     *
     * <p>Runs on region worker threads, possibly several at once. It must not block, load or
     * generate chunks, or wait for the main thread.
     */
    @Nullable
    ChunkAccess resolve(ServerLevel level, int chunkX, int chunkZ, ChunkStatus status);
}
