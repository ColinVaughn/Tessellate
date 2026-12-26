package org.texboobcat.tessellate.region;

import net.minecraft.world.level.block.entity.TickingBlockEntity;

import javax.annotation.Nullable;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.Consumer;

// Takes the place of the flat list iterator in vanilla's Level.tickBlockEntities loop, so the
// loop's own checks still run and only the order changes. A region's timer stops when the walk
// moves past its last ticker.
final class RegionOrderedTickers implements Iterator<TickingBlockEntity> {

    // The level's own list, which remains the source of truth for membership.
    private final List<TickingBlockEntity> backing;
    private final List<Region> regions;
    private final List<List<TickingBlockEntity>> buffers;
    private final Consumer<TickingBlockEntity> onRemove;

    private int bufferIndex = -1;
    private int withinBuffer;
    private long regionStartNanos;
    @Nullable
    private TickingBlockEntity last;

    RegionOrderedTickers(List<TickingBlockEntity> backing,
                         List<Region> regions,
                         List<List<TickingBlockEntity>> buffers,
                         Consumer<TickingBlockEntity> onRemove) {
        this.backing = backing;
        this.regions = regions;
        this.buffers = buffers;
        this.onRemove = onRemove;
        advanceToNonEmptyBuffer();
    }

    private void advanceToNonEmptyBuffer() {
        closeCurrentRegion();
        this.bufferIndex++;
        this.withinBuffer = 0;
        while (this.bufferIndex < this.buffers.size() && this.buffers.get(this.bufferIndex).isEmpty()) {
            this.bufferIndex++;
        }
        if (this.bufferIndex < this.buffers.size()) {
            this.regionStartNanos = System.nanoTime();
        }
    }

    private void closeCurrentRegion() {
        if (this.bufferIndex < 0 || this.bufferIndex >= this.buffers.size()) {
            return;
        }
        Region region = this.regions.get(this.bufferIndex);
        if (region != null) {
            region.recordBlockEntityTick(System.nanoTime() - this.regionStartNanos);
        }
    }

    @Override
    public boolean hasNext() {
        while (this.bufferIndex < this.buffers.size()
            && this.withinBuffer >= this.buffers.get(this.bufferIndex).size()) {
            advanceToNonEmptyBuffer();
        }
        return this.bufferIndex < this.buffers.size();
    }

    @Override
    public TickingBlockEntity next() {
        if (!hasNext()) {
            throw new NoSuchElementException();
        }
        this.last = this.buffers.get(this.bufferIndex).get(this.withinBuffer++);
        return this.last;
    }

    // Vanilla calls this for removed block entities. Only the level's list needs it, as the buffers
    // are rebuilt every tick.
    @Override
    public void remove() {
        if (this.last == null) {
            throw new IllegalStateException("remove() before next()");
        }
        this.backing.remove(this.last);
        this.onRemove.accept(this.last);
        this.last = null;
    }
}
