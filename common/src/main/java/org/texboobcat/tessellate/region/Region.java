package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;

import java.util.Set;

// A connected component of entity-ticking sections. Free of Minecraft types so it stays
// unit-testable.
public final class Region {

    private static final double PACE_TICKS = 40.0;
    private static final int RING = 1 << 16;

    private final int id;
    private final int sectionShift;
    private final LongSet sections = new LongOpenHashSet();
    private final LongSet sectionsView = LongSets.unmodifiable(this.sections);

    private volatile long lastTickNanos;
    private volatile long lastBlockEntityNanos;
    private volatile double lastTickShare = 1.0;
    private volatile int passes;
    private int passesSeen;
    private double pace = 1.0;
    private volatile int lastWorkerIndex = -1;
    private volatile String lastThreadName = "not run";

    // Set by RegionThrottle for an over-budget region; see currentSlice().
    private volatile int sliceWidth = RING;
    private volatile int sliceStart;

    // Counts passes rather than server ticks; see currentSlice().
    private volatile long sliceCursor;

    private volatile long costNanos;

    // Compared by identity. Replaced as a whole while the region is idle.
    private volatile Set<Object> linkedTo = Set.of();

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

    void linkTo(Set<Object> owners) {
        this.linkedTo = owners;
    }

    // Whether a RegionLink of this owner is near the region.
    public boolean isLinkedTo(Object owner) {
        return this.linkedTo.contains(owner);
    }

    public boolean ownsSection(long section) {
        return this.sections.contains(section);
    }

    // Section coordinates, both ends included.
    boolean hasSectionWithin(int minX, int maxX, int minZ, int maxZ) {
        for (LongIterator it = this.sections.iterator(); it.hasNext(); ) {
            if (RegionSectionPos.isWithin(it.nextLong(), minX, maxX, minZ, maxZ)) {
                return true;
            }
        }
        return false;
    }

    public boolean ownsChunk(int chunkX, int chunkZ) {
        return this.sections.contains(RegionSectionPos.fromChunk(chunkX, chunkZ, this.sectionShift));
    }

    public boolean ownsChunkLong(long chunkPos) {
        return this.sections.contains(RegionSectionPos.fromChunkLong(chunkPos, this.sectionShift));
    }

    public void recordTick(long nanos) {
        recordTick(nanos, tickShare());
    }

    void recordTick(long nanos, double share) {
        this.lastTickNanos = nanos;
        this.lastTickShare = share;
        this.passes++;
    }

    // Main thread only, once per server tick.
    void updatePace() {
        int done = this.passes;
        this.pace += (Math.min(1, done - this.passesSeen) - this.pace) / PACE_TICKS;
        this.passesSeen = done;
    }

    // For modes in which every region keeps up with the server.
    void resetPace() {
        this.pace = 1.0;
        this.passesSeen = this.passes;
    }

    // How many of its ticks the region finishes per server tick, over the last seconds. Below 1
    // for a region that needs several server ticks for one of its own.
    public double pace() {
        return this.pace;
    }

    double lastTickShare() {
        return this.lastTickShare;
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
        return Math.ceilDiv(RING, this.sliceWidth);
    }

    public void setTickDivisor(int divisor) {
        this.sliceWidth = Math.ceilDiv(RING, Math.max(1, divisor));
    }

    public double tickShare() {
        return this.sliceWidth / (double) RING;
    }

    void setTickShare(double share) {
        this.sliceWidth = Math.clamp((long) (share * RING), 1, RING);
    }

    // -1 when unthrottled. Rotates with the region's passes, not server ticks: a region that only
    // starts every other tick would otherwise never run some members.
    public int currentSlice() {
        return this.sliceWidth >= RING ? -1 : this.sliceStart;
    }

    // Main thread only, before anything reads the slice for the tick, and only once a pass has
    // begun with the current one.
    public void advanceSlice() {
        this.sliceCursor++;
        this.sliceStart = this.sliceStart + this.sliceWidth & RING - 1;
    }

    int sliceWidth() {
        return this.sliceWidth;
    }

    // Counts up from 0, unlike currentSlice().
    long sliceNumber() {
        return this.sliceCursor;
    }

    public boolean memberInSlice(int memberKey, int slice) {
        return isInSlice(memberKey, slice, this.sliceWidth);
    }

    // Members sit on a ring of RING places and a slice is a window on it. Multiplying by 2^32 /
    // golden ratio spreads consecutive entity ids evenly, so equal slices cost about the same.
    static boolean isInSlice(int memberKey, int start, int width) {
        return start < 0 || ((memberKey * 0x9E3779B9 >>> 16) - start & RING - 1) < width;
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
