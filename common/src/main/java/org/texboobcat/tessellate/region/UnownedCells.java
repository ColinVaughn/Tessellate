package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import java.util.function.IntPredicate;

// Decides which unowned cells may tick their block entities in a server tick, and which regions
// have to let them go first. Main thread only.
//
// The main thread ticks those block entities, and they search cells a region's worker also reads
// and writes. While such a region is still running they skip the tick, as its own members do, so
// the main thread never waits. In return the region does not start again until they had their turn.
// Without that, a region that always finishes just before it is started again would starve them.
final class UnownedCells {

    // How long a cell waits before it also holds back regions that are idle now. See Wait.
    static final int PATIENCE_TICKS = 20;

    // A beacon's 50 blocks and the margin of an entity search.
    private static final int OWN_REACH_BLOCKS = 52;

    private final Regionizer regionizer;
    private final IntPredicate running;
    private final int radius;

    private long tick;
    // Answers of this tick: one per cell, or a region finishing halfway would let only some of its
    // block entities tick.
    private final LongOpenHashSet free = new LongOpenHashSet();
    private Long2ObjectOpenHashMap<Wait> waiting = new Long2ObjectOpenHashMap<>();
    private Long2ObjectOpenHashMap<Wait> waitingBefore = new Long2ObjectOpenHashMap<>();
    private final IntOpenHashSet held = new IntOpenHashSet();

    private final IntOpenHashSet runningNearby = new IntOpenHashSet();
    private final IntOpenHashSet idleNearby = new IntOpenHashSet();

    // Between two regions that both overrun, one is often running while the other is idle. So after
    // a while a cell also holds back the idle ones, until all of them are idle at once: only those
    // it has seen running, since one that is always done in time is never in the way. Every other
    // stretch, so that a region stuck for long costs its neighbours half their ticks and not all.
    private static final class Wait {
        private final long since;
        private final IntOpenHashSet seenRunning = new IntOpenHashSet();

        private Wait(long since) {
            this.since = since;
        }

        private boolean holdsIdleRegions(long tick) {
            return (tick - this.since) / PATIENCE_TICKS % 2L == 1L;
        }
    }

    UnownedCells(Regionizer regionizer, IntPredicate running) {
        this.regionizer = regionizer;
        this.running = running;
        this.radius = radius(regionizer.sectionShift());
    }

    // Every region the search of a beacon anywhere in the cell would wait for: the search takes the
    // cells its box touches, and then the reach of a worker. A conduit's can reach further, and then
    // the search itself waits.
    static int radius(int sectionShift) {
        return SectionLeases.cellsWithin(OWN_REACH_BLOCKS, sectionShift)
            + SectionLeases.reach(sectionShift);
    }

    // Before anything asks in a server tick. A cell that nobody asks about stops waiting.
    void beginTick(long serverTick) {
        this.tick = serverTick;
        this.free.clear();
        this.held.clear();
        Long2ObjectOpenHashMap<Wait> last = this.waiting;
        this.waiting = this.waitingBefore;
        this.waitingBefore = last;
        this.waiting.clear();
    }

    boolean mayTick(long cell) {
        if (this.free.contains(cell)) {
            return true;
        }
        if (this.waiting.containsKey(cell)) {
            return false;
        }
        findRegionsNear(cell);
        if (this.runningNearby.isEmpty()) {
            this.free.add(cell);
            return true;
        }
        startWaiting(cell);
        return false;
    }

    // Whether the cell was refused in the given tick. No tick begins here any more once ticking has
    // fallen back to serial, and then nothing waits.
    boolean isWaiting(long serverTick, long cell) {
        return serverTick == this.tick && this.waiting.containsKey(cell);
    }

    // Whether the region must not start in this server tick.
    boolean holds(int regionId) {
        return this.held.contains(regionId);
    }

    private void startWaiting(long cell) {
        Wait wait = this.waitingBefore.get(cell);
        if (wait == null) {
            wait = new Wait(this.tick);
        }
        this.waiting.put(cell, wait);
        wait.seenRunning.addAll(this.runningNearby);
        // They may be done by the time regions are started.
        this.held.addAll(this.runningNearby);
        if (wait.holdsIdleRegions(this.tick)) {
            for (IntIterator it = this.idleNearby.iterator(); it.hasNext(); ) {
                int id = it.nextInt();
                if (wait.seenRunning.contains(id)) {
                    this.held.add(id);
                }
            }
        }
    }

    private void findRegionsNear(long cell) {
        this.runningNearby.clear();
        this.idleNearby.clear();
        int cellX = RegionSectionPos.x(cell);
        int cellZ = RegionSectionPos.z(cell);
        Region last = null;
        for (int dx = -this.radius; dx <= this.radius; dx++) {
            for (int dz = -this.radius; dz <= this.radius; dz++) {
                Region region = this.regionizer.regionForSection(
                    RegionSectionPos.pack(cellX + dx, cellZ + dz));
                if (region != null && region != last) {
                    last = region;
                    addNearby(region.id());
                }
            }
        }
    }

    // Asks once per region whether it is running: it can finish at any moment.
    private void addNearby(int id) {
        if (!this.runningNearby.contains(id) && !this.idleNearby.contains(id)) {
            (this.running.test(id) ? this.runningNearby : this.idleNearby).add(id);
        }
    }
}
