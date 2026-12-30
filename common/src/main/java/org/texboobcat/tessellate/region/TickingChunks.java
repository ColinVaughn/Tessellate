package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.LongFunction;

/**
 * The chunks of a {@link TickingChunkSet} that tick this tick. Each lookup takes several scattered
 * memory reads, so it is worth splitting across threads.
 */
public final class TickingChunks {

    private static final class Part implements Runnable {
        private final long[] positions;
        private final int from;
        private final int to;
        private final LongFunction<ChunkHolder> holders;
        private final LevelChunk[] chunks;
        private final ChunkPos[] chunkPositions;
        private final LongArrayList notTicking = new LongArrayList();
        private int count;

        private Part(long[] positions, int from, int to, LongFunction<ChunkHolder> holders) {
            this.positions = positions;
            this.from = from;
            this.to = to;
            this.holders = holders;
            this.chunks = new LevelChunk[to - from];
            this.chunkPositions = new ChunkPos[to - from];
        }

        @Override
        public void run() {
            int found = 0;
            for (int i = this.from; i < this.to; i++) {
                ChunkHolder holder = this.holders.apply(this.positions[i]);
                LevelChunk chunk = holder == null ? null : holder.getTickingChunk();
                if (chunk == null) {
                    this.notTicking.add(this.positions[i]);
                } else {
                    this.chunks[found] = chunk;
                    this.chunkPositions[found++] = chunk.getPos();
                }
            }
            this.count = found;
        }
    }

    private final List<Part> parts = new ArrayList<>();
    private final LongFunction<ChunkHolder> holders;

    public TickingChunks(TickingChunkSet set, int mostParts, LongFunction<ChunkHolder> holders) {
        this.holders = holders;
        long[] positions = set.positions();
        int[] bounds = LevelScans.bounds(positions.length, LevelScans.SMALLEST_PART, mostParts);
        for (int part = 0; part + 1 < bounds.length; part++) {
            this.parts.add(new Part(positions, bounds[part], bounds[part + 1], holders));
        }
    }

    public List<Runnable> parts() {
        return List.copyOf(this.parts);
    }

    /**
     * Call after the parts ran, on the thread that makes chunks tick. Also removes chunks from the
     * set that stopped ticking.
     */
    public void forEach(TickingChunkSet set, BiConsumer<LevelChunk, ChunkPos> action) {
        for (Part part : this.parts) {
            // Keep chunks that started ticking since the part ran, or are about to: they may not be
            // reported again.
            part.notTicking.removeIf(pos -> {
                ChunkHolder holder = this.holders.apply(pos);
                return holder != null && (holder.getTickingChunk() != null
                    || ChunkLevel.isBlockTicking(holder.getTicketLevel()));
            });
            set.forget(part.notTicking);
            for (int i = 0; i < part.count; i++) {
                action.accept(part.chunks[i], part.chunkPositions[i]);
            }
        }
    }
}
