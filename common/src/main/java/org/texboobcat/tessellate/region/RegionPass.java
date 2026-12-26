package org.texboobcat.tessellate.region;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;

import javax.annotation.Nullable;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

// One tick of a region: each of its entities, block entities and so on once. If the region has to
// stop in between, the pass keeps its place and goes on in the region's next turn.
final class RegionPass {

    // Null for work handed over from another region: its cost says nothing about a whole pass.
    @Nullable private final LevelRegionIndex.RegionRun run;
    private final long gameTime;
    // Scheduled ticks, chunks and block events, in vanilla's order. Each returns true once done.
    private final List<BooleanSupplier> blockSteps;
    private final WorkCursor<Entity> entities;
    private final WorkCursor<TickingBlockEntity> tickers;
    private final Runnable onEnd;
    // When the block entities were last known to be in the region.
    private long topologyVersion;
    private int nextStep;
    private boolean whole = true;
    private long entityNanos;
    private long blockEntityNanos;

    RegionPass(@Nullable LevelRegionIndex.RegionRun run, long gameTime, long topologyVersion,
               List<BooleanSupplier> blockSteps, List<Entity> entities,
               List<TickingBlockEntity> tickers, Runnable onEnd) {
        this.run = run;
        this.gameTime = gameTime;
        this.topologyVersion = topologyVersion;
        this.blockSteps = blockSteps;
        this.entities = new WorkCursor<>(entities);
        this.tickers = new WorkCursor<>(tickers);
        this.onEnd = onEnd;
    }

    // Returns true once the pass is done. All of it sees the game time it began at.
    boolean advance(Consumer<Entity> entityTick, LevelRegionIndex.RegionalLevelAccess level) {
        RegionWorkers.useGameTime(this.gameTime);
        long start = RegionWorkers.workNanos();
        boolean reachedTickers;
        try {
            reachedTickers = advanceBlocks() && advanceEntities(entityTick);
        } finally {
            this.entityNanos += RegionWorkers.workNanos() - start;
        }
        if (!reachedTickers) {
            return false;
        }
        start = RegionWorkers.workNanos();
        try {
            return this.tickers.finished()
                || level.tessellate$tickRegionalBlockEntities(this.tickers);
        } finally {
            this.blockEntityNanos += RegionWorkers.workNanos() - start;
        }
    }

    // Pistons ask whether they are in this part of the tick.
    private boolean advanceBlocks() {
        RegionWorkers.tickingBlocks(true);
        try {
            return advanceSteps();
        } finally {
            RegionWorkers.tickingBlocks(false);
        }
    }

    private boolean advanceSteps() {
        while (this.nextStep < this.blockSteps.size()) {
            if (!this.blockSteps.get(this.nextStep).getAsBoolean()) {
                return false;
            }
            this.nextStep++;
            if (RegionWorkers.shouldStop()) {
                return false;
            }
        }
        return true;
    }

    private boolean advanceEntities(Consumer<Entity> entityTick) {
        if (this.entities.finished()) {
            return true;
        }
        PhaseStats.measure(PhaseStats.Phase.ENTITIES, () -> this.entities.advance(entityTick));
        return this.entities.finished() && !RegionWorkers.shouldStop();
    }

    // Once per pass, whether it was done or given up.
    void end() {
        this.onEnd.run();
    }

    void recordCost() {
        if (this.whole && this.run != null) {
            this.run.region().recordTick(this.entityNanos, this.run.share());
            this.run.region().recordBlockEntityTick(this.blockEntityNanos);
        }
    }

    // Main thread, before the pass goes on: what left the region meanwhile ticks elsewhere.
    void keepEntities(Predicate<Entity> stillHere) {
        this.entities.take(entity -> !stillHere.test(entity));
    }

    // Block entities only leave with their chunk.
    void keepTickers(long topologyVersion, Predicate<TickingBlockEntity> stillHere) {
        if (this.topologyVersion != topologyVersion) {
            this.topologyVersion = topologyVersion;
            this.tickers.take(ticker -> !stillHere.test(ticker));
        }
    }

    // Takes out the entities and block entities left that go to another region. Scheduled ticks and
    // block events need no hand-over: they are still queued, and move with their chunks. Chunks the
    // pass has not got to miss their random ticks this once.
    RegionPass split(Predicate<Entity> entityMoves, Predicate<TickingBlockEntity> tickerMoves) {
        this.whole = false;
        return new RegionPass(null, this.gameTime, this.topologyVersion, List.of(),
            this.entities.take(entityMoves), this.tickers.take(tickerMoves), () -> { });
    }

    void append(RegionPass part) {
        this.whole = false;
        this.entities.add(part.entities.remaining());
        this.tickers.add(part.tickers.remaining());
        this.topologyVersion = Math.min(this.topologyVersion, part.topologyVersion);
    }
}
