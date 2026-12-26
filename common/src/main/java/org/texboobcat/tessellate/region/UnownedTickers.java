package org.texboobcat.tessellate.region;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.TickingBlockEntity;

import java.util.ArrayList;
import java.util.List;

// Picks the unowned block entities the main thread may tick now. Those near a region that is still
// running skip the tick; see UnownedCells.
final class UnownedTickers {

    private final LevelRegionIndex index;
    private final UnownedCells cells;

    // Tickers of one chunk mostly sit next to each other in the list, so a chunk is looked up once
    // per run of them.
    private long lastChunk;
    private boolean lastAnswer;

    UnownedTickers(LevelRegionIndex index) {
        this.index = index;
        this.cells = new UnownedCells(index.regionizer(), id -> !index.regionIdle(id));
    }

    // Returns the given list itself if nothing has to skip.
    List<TickingBlockEntity> ready(long serverTick, List<TickingBlockEntity> tickers) {
        this.cells.beginTick(serverTick);
        if (tickers.isEmpty() || !RegionWorkers.anyTaskInFlight()
            || !this.index.level().tickRateManager().runsNormally()) {
            return tickers;
        }
        this.lastChunk = ChunkPos.INVALID_CHUNK_POS;
        for (int i = 0; i < tickers.size(); i++) {
            if (!mayTick(tickers.get(i))) {
                return withoutSkipped(tickers, i);
            }
        }
        return tickers;
    }

    private List<TickingBlockEntity> withoutSkipped(List<TickingBlockEntity> tickers, int first) {
        List<TickingBlockEntity> kept = new ArrayList<>(tickers.subList(0, first));
        for (TickingBlockEntity ticker : tickers.subList(first + 1, tickers.size())) {
            if (mayTick(ticker)) {
                kept.add(ticker);
            }
        }
        return kept;
    }

    boolean holds(Region region) {
        return this.cells.holds(region.id());
    }

    boolean isWaiting(long serverTick, BlockPos pos) {
        return this.cells.isWaiting(serverTick, cellOf(ChunkPos.asLong(pos)));
    }

    private boolean mayTick(TickingBlockEntity ticker) {
        // Null while Lithium has the block entity asleep: it does not tick, so no region should
        // wait for it.
        BlockPos pos = ticker.getPos();
        if (pos == null) {
            return true;
        }
        long chunk = ChunkPos.asLong(pos);
        if (chunk != this.lastChunk) {
            this.lastChunk = chunk;
            // Most unowned chunks are loaded but not ticking.
            this.lastAnswer = !this.index.level().shouldTickBlocksAt(chunk)
                || this.cells.mayTick(cellOf(chunk));
        }
        return this.lastAnswer || isMovingPiston(pos);
    }

    // The scheduled ticks and block events that drive pistons go on beside a running region, and a
    // piston that retracts while its block is still moving leaves the block behind. So a moving
    // block keeps its timing and only pushes no entities; see PistonMovingBlockEntityMixin.
    private boolean isMovingPiston(BlockPos pos) {
        return this.index.level().getBlockState(pos).is(Blocks.MOVING_PISTON);
    }

    private long cellOf(long chunk) {
        return RegionSectionPos.fromChunkLong(chunk, this.index.regionizer().sectionShift());
    }
}
