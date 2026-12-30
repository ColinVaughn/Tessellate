package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.longs.LongCollection;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import javax.annotation.Nullable;

/**
 * The positions of a level's ticking chunks. Vanilla checks every loaded chunk each tick, but most
 * of them do not tick, especially when players are far apart or move fast.
 *
 * <p>Chunks are added when they start to tick. Another mod's chunk loading may not report that, so
 * ServerChunkCacheMixin also walks all loaded chunks to find missing ones. Nothing reports when a
 * chunk stops, so users must check that each chunk still ticks and {@link #forget} it if not.
 */
public final class TickingChunkSet {

    // Implemented by ChunkMap.
    public interface Access {
        TickingChunkSet tessellate$tickingChunks();
    }

    private final LongOpenHashSet chunks = new LongOpenHashSet();
    @Nullable private long[] positions;

    /** Returns whether the set changed. */
    public synchronized boolean changed(long chunkPos, boolean ticks) {
        if (ticks ? this.chunks.add(chunkPos) : this.chunks.remove(chunkPos)) {
            this.positions = null;
            return true;
        }
        return false;
    }

    /** Shared array; do not modify. */
    public synchronized long[] positions() {
        if (this.positions == null) {
            this.positions = this.chunks.toLongArray();
        }
        return this.positions;
    }

    public synchronized void forget(LongCollection notTicking) {
        if (!notTicking.isEmpty() && this.chunks.removeAll(notTicking)) {
            this.positions = null;
        }
    }
}
