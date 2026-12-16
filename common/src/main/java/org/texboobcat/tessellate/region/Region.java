package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;

// A connected component of entity-ticking sections. Free of Minecraft types so it stays
// unit-testable.
public final class Region {

    private final int id;
    private final int sectionShift;
    private final LongSet sections = new LongOpenHashSet();
    private final LongSet sectionsView = LongSets.unmodifiable(this.sections);

    private volatile long lastTickNanos;
    private volatile long lastBlockEntityNanos;
    private volatile int lastWorkerIndex = -1;
    private volatile String lastThreadName = "not run";

    // Set by RegionThrottle for an over-budget region; see currentSlice().
    private volatile int tickDivisor = 1;

    // Spreads throttled regions across the cycle; otherwise regions sharing a divisor would all
    // fire on the same tick and recreate the spike the throttle removes.
    private volatile int phase;

    // Counts dispatches rather than server ticks; see currentSlice().
    private volatile long sliceCursor;
    private boolean skippedThisTick;

    private volatile long costNanos;

    public Region(int id, int sectionShift) {
        this.id = id;
        this.sectionShift = sectionShift;
    }

    public int id() {
        return this.id;
    }

    public int sectionCount() {
        return this.sections.size();
    }

    // Live view: only the regionizer mutates it.
    public LongSet sections() {
        return this.sectionsView;
    }

    void addSection(long section) {
        this.sections.add(section);
    }

    void removeSection(long section) {
        this.sections.remove(section);
    }

    void addAllSections(LongSet other) {
        this.sections.addAll(other);
    }

    public boolean ownsSection(long section) {
        return this.sections.contains(section);
    }

    public boolean ownsChunk(int chunkX, int chunkZ) {
        return this.sections.contains(RegionSectionPos.fromChunk(chunkX, chunkZ, this.sectionShift));
    }

    public boolean ownsChunkLong(long chunkPos) {
        return this.sections.contains(RegionSectionPos.fromChunkLong(chunkPos, this.sectionShift));
    }

    public void recordTick(long nanos) {
        this.lastTickNanos = nanos;
    }

    public long lastTickNanos() {
        return this.lastTickNanos;
    }

    public void recordBlockEntityTick(long nanos) {
        this.lastBlockEntityNanos = nanos;
    }

    public long lastBlockEntityNanos() {
        return this.lastBlockEntityNanos;
    }

    public void recordExecutionThread(String threadName, int workerIndex) {
        this.lastThreadName = threadName;
        this.lastWorkerIndex = workerIndex;
    }

    public String lastThreadName() {
        return this.lastThreadName;
    }

    public int lastWorkerIndex() {
        return this.lastWorkerIndex;
    }

    public int tickDivisor() {
        return this.tickDivisor;
    }

    public void setTickDivisor(int divisor) {
        if (divisor != this.tickDivisor) {
            this.tickDivisor = divisor;
            this.phase = divisor <= 1 ? 0 : Math.floorMod(this.id * 2654435761L, divisor);
        }
    }

    // -1 when unthrottled. A throttled region runs a 1/divisor share of its members every tick
    // rather than all of them every divisor-th tick, spreading the cost evenly.
    //
    // Rotates on dispatches, not server ticks: keyed to the server tick, a region skipped on a
    // regular pattern (every other tick with an even divisor) never ran some members at all.
    public int currentSlice() {
        return this.tickDivisor <= 1 ? -1 : Math.floorMod(this.sliceCursor + this.phase, this.tickDivisor);
    }

    // Main thread only.
    public void markSkipped() {
        this.skippedThisTick = true;
    }

    // Main thread only, once per level tick, before anything computes a slice for the tick.
    public void advanceSlice() {
        if (this.skippedThisTick) {
            this.skippedThisTick = false;
        } else {
            this.sliceCursor++;
        }
    }

    public boolean memberInSlice(int memberKey, int slice) {
        return slice < 0 || Math.floorMod(memberKey, this.tickDivisor) == slice;
    }

    public int phase() {
        return this.phase;
    }

    public long costNanos() {
        return this.costNanos;
    }

    public void updateCost(long entityNanos, long blockEntityNanos) {
        long observed = entityNanos + blockEntityNanos;
        // Smoothed so one expensive tick cannot swing the divisor and make the throttle oscillate.
        this.costNanos = this.costNanos == 0 ? observed : (this.costNanos * 3 + observed) / 4;
    }

    @Override
    public String toString() {
        return "Region#" + this.id + "{sections=" + this.sections.size() + "}";
    }
}
