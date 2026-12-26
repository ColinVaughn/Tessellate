package org.texboobcat.tessellate.region;

import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import org.texboobcat.tessellate.guard.RegionThreadContext;

import javax.annotation.Nullable;
import java.util.Arrays;

// Used by one worker thread. Holds only the running region's own chunks, which cannot unload before
// the region stops (LevelRegionIndex.finishTicksAround).
public final class WorkerChunkCache {

    private static final int SIDE = 4;

    private final LevelChunk[] chunks = new LevelChunk[SIDE * SIDE];

    @Nullable
    public LevelChunk get(Level level, int x, int z) {
        LevelChunk chunk = this.chunks[slot(x, z)];
        return chunk != null && chunk.getPos().x == x && chunk.getPos().z == z
            && chunk.getLevel() == level ? chunk : null;
    }

    public void offer(LevelChunk chunk, int x, int z) {
        RegionThreadContext.Binding binding = RegionThreadContext.currentBinding();
        if (binding != null && !(chunk instanceof EmptyLevelChunk)
            && binding.region().ownsChunk(x, z)) {
            this.chunks[slot(x, z)] = chunk;
        }
    }

    void clear() {
        Arrays.fill(this.chunks, null);
    }

    private static int slot(int x, int z) {
        return (x & SIDE - 1) * SIDE + (z & SIDE - 1);
    }
}
