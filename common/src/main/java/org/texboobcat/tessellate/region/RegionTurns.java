package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.slf4j.Logger;
import org.texboobcat.tessellate.Config;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

// Gives the regions of a level their turn each server tick, and keeps what a region had to leave
// unfinished for its next one.
final class RegionTurns {

    private static final Logger LOGGER = LogUtils.getLogger();

    record Counts(int started, int skipped, int throttled, int unfinished) {
    }

    private final LevelRegionIndex index;
    private final Function<Region, RegionTickState> states;
    private final List<Region> late = new ArrayList<>();
    @Nullable private RegionTickWork lateWork;

    RegionTurns(LevelRegionIndex index, Function<Region, RegionTickState> states) {
        this.index = index;
        this.states = states;
    }

    // Main thread. Does not wait for the regions it starts.
    Counts start(Collection<Region> regions, RegionTickWork work, Predicate<Region> mayStart) {
        List<RegionTickState> behind = new ArrayList<>();
        List<RegionTickState> ready = new ArrayList<>(regions.size());
        AtomicInteger passesLeft = new AtomicInteger();
        int skipped = 0;
        int throttled = 0;
        dropLate();
        this.lateWork = work;
        Set<Region> done = takeOver(regions, work);
        for (Region region : regions) {
            RegionTickState state = this.states.apply(region);
            if (region.tickDivisor() > 1) {
                throttled++;
            }
            boolean idle = done.contains(region);
            if (!idle || !mayStart.test(region)) {
                skipped++;
                if (idle) {
                    sitOut(region, state, work);
                } else {
                    this.late.add(region);
                }
                continue;
            }
            passesLeft.incrementAndGet();
            boolean wasBehind = prepare(region, state, work,
                () -> endBlockEntityPass(passesLeft, region, work));
            (wasBehind ? behind : ready).add(state);
        }
        if (passesLeft.get() == 0 && work.entityPhase()) {
            work.level().tessellate$finishRegionalBlockEntities();
        }
        // Those that have waited longest for a worker go first, or with more slow regions than
        // workers the last ones would never run. Among the others, those with work left over.
        int unfinished = behind.size();
        behind.addAll(ready);
        behind.sort(Comparator.comparingLong(state -> state.gate().lastRunTick()));
        queue(behind);
        return new Counts(behind.size(), skipped, throttled, unfinished);
    }

    void dropLate() {
        this.late.clear();
        this.lateWork = null;
    }

    boolean hasLate() {
        return !this.late.isEmpty();
    }

    // Main thread, between server ticks. Starts regions that were still running when this tick's
    // turns were handed out, so one that needs 55 ms does not have to wait until 100 ms.
    int startLate(Predicate<Region> mayStart) {
        List<Region> stopped = new ArrayList<>(this.late);
        stopped.removeIf(region -> this.states.apply(region).isInFlight());
        // Replaying global work would block on every region; the next server tick does it.
        if (stopped.isEmpty() || DeferredMainThreadWork.needsAllRegions()) {
            return 0;
        }
        this.late.removeAll(stopped);
        RegionTickWork work = this.lateWork;
        this.index.takeOverWhatRegionsMade(work);
        List<RegionTickState> ready = new ArrayList<>(stopped.size());
        for (Region region : stopped) {
            RegionTickState state = this.states.apply(region);
            if (!state.isInFlight() && mayStart.test(region)) {
                prepare(region, state, work, () -> { });
                ready.add(state);
            }
        }
        queue(ready);
        return ready.size();
    }

    // The regions that can start, with everything they made in the lists of this server tick. The
    // replay can stop regions or outlast them, and what those made needs another one.
    private Set<Region> takeOver(Collection<Region> regions, RegionTickWork work) {
        Set<Region> done = new ReferenceOpenHashSet<>();
        while (addIdle(regions, done)) {
            this.index.takeOverWhatRegionsMade(work);
        }
        return done;
    }

    private boolean addIdle(Collection<Region> regions, Set<Region> done) {
        boolean added = false;
        for (Region region : regions) {
            if (!this.states.apply(region).isInFlight()) {
                added |= done.add(region);
            }
        }
        return added;
    }

    // For barrier mode, where every region runs to the end of its pass.
    List<Runnable> barrierTasks(Collection<Region> regions, RegionTickWork work) {
        List<Runnable> tasks = new ArrayList<>(regions.size());
        for (Region region : regions) {
            RegionTickState state = this.states.apply(region);
            state.dropTurn();
            RegionTurn turn = newTurn(region, state, work, null, () -> { });
            tasks.add(turn::run);
        }
        return tasks;
    }

    // Returns whether the region had work left from its last turn.
    private boolean prepare(Region region, RegionTickState state, RegionTickWork work,
                            Runnable onEnd) {
        boolean missedPass = !state.startedNewPass();
        // A region that was still running missed the slice change at the start of the tick.
        if (state.hasBegunSlice(region.sliceNumber())) {
            region.advanceSlice();
        }
        RegionPass carried = takeCarried(region, state);
        state.beginTurn(newTurn(region, state, work, carried, onEnd));
        return missedPass || carried != null;
    }

    private void sitOut(Region region, RegionTickState state, RegionTickWork work) {
        if (work.entityPhase()) {
            RegionPass carried = takeCarried(region, state);
            Set<Entity> players = state.members(LevelRegionIndex.runFor(region)).players();
            state.beginTurn(new RegionTurn(this.index, region, work, players, carried, null));
        }
    }

    @Nullable
    private RegionPass takeCarried(Region region, RegionTickState state) {
        RegionPass carried = state.takeCarried();
        if (carried != null) {
            carried.keepEntities(state::holds);
            carried.keepTickers(this.index.topologyVersion(),
                ticker -> this.index.blockEntities().regionOf(ticker) == region);
        }
        return carried;
    }

    private RegionTurn newTurn(Region region, RegionTickState state, RegionTickWork work,
                               @Nullable RegionPass carried, Runnable onEnd) {
        LevelRegionIndex.RegionRun run = LevelRegionIndex.runFor(region);
        RegionTickState.Members members = work.entityPhase()
            ? state.members(run)
            : RegionTickState.Members.NONE;
        List<TickingBlockEntity> tickers = work.entityPhase()
            ? this.index.blockEntities().dueIn(run, work.tickersOf(region.id()))
            : List.of();
        RegionPass next = new RegionPass(run, work.gameTime(), this.index.topologyVersion(),
            work.blockSteps(run), members.due(), tickers, onEnd);
        return new RegionTurn(this.index, region, work, members.players(), carried, next);
    }

    private void queue(List<RegionTickState> turns) {
        long stopAt = RegionGate.CLOCK.stopAt(System.nanoTime(),
            (long) (Config.targetTickMillis * 1_000_000.0),
            (long) (Config.regionBudgetMillis * 1_000_000.0));
        for (RegionTickState state : turns) {
            if (state.gate().tryQueue(stopAt)) {
                submit(state);
            }
        }
    }

    // A region the main thread took back may still have its task in the pool. That one does.
    private void submit(RegionTickState state) {
        if (!state.gate().needsTask()) {
            return;
        }
        Consumer<Throwable> onFailure = failure -> {
            RegionTracker.degradeToSerial("region#" + state.regionId()
                + " threw on a worker thread: " + failure, failure);
            LOGGER.error("tessellate: region tick failed on a worker thread", failure);
        };
        try {
            if (state.gate().isUrgent()) {
                RegionWorkers.submitFirst(() -> run(state), onFailure);
            } else {
                RegionWorkers.submit(() -> run(state), onFailure);
            }
        } catch (RuntimeException | Error failure) {
            // Or a later lease on the region would wait forever.
            state.gate().cancel();
            throw failure;
        }
    }

    private void run(RegionTickState state) {
        RegionGate gate = state.gate();
        if (!gate.tryStart()) {
            return;
        }
        RegionTurn turn = state.turn();
        boolean unfinished = false;
        RegionWorkers.beginRun(gate);
        try {
            unfinished = !turn.run();
        } finally {
            RegionWorkers.endRun();
            // Flush compat batches while still running; after the release the region's next turn
            // could race the flush.
            RegionWorkers.runTaskEndHooksNow();
            if (unfinished && gate.tryRequeue()) {
                submit(state);
            } else {
                // In this order, or the main thread could look for the broadcast before it is there.
                try {
                    turn.broadcastIsQueued();
                    broadcast(turn);
                } finally {
                    gate.release();
                }
            }
        }
    }

    private void broadcast(RegionTurn turn) {
        DeferredMainThreadWork.deferForRegion(
            MainThreadBoundaries.Boundary.CHUNK_PLAYER_BROADCASTS, this.index.levelKey(),
            turn.region().id(),
            () -> turn.work().chunks().finishRegion().accept(turn.region()));
    }

    private void endBlockEntityPass(AtomicInteger passesLeft, Region region, RegionTickWork work) {
        if (passesLeft.decrementAndGet() == 0 && work.entityPhase()) {
            DeferredMainThreadWork.deferForRegion(
                MainThreadBoundaries.Boundary.BLOCK_ENTITY_REGISTRATION, this.index.levelKey(),
                region.id(), work.level()::tessellate$finishRegionalBlockEntities);
        }
    }

    // Main thread, with the regions idle and the entities already in their new regions.
    void split(Region original, List<Region> splitOff, Function<TickingBlockEntity, Region> owner) {
        RegionTickState source = this.states.apply(original);
        RegionPass rest = source.takeCarried();
        if (rest == null) {
            return;
        }
        for (Region region : splitOff) {
            RegionTickState target = this.states.apply(region);
            target.carry(rest.split(target::holds, ticker -> owner.apply(ticker) == region));
        }
        source.carry(rest);
    }
}
