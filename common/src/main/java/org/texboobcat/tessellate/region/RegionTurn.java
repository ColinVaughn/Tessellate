package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.objects.ReferenceLinkedOpenHashSet;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import org.texboobcat.tessellate.guard.RegionThreadContext;

import javax.annotation.Nullable;
import java.util.Set;
import java.util.function.Predicate;

// What a region does in one server tick: the rest of the pass it had to leave last time, then a new
// one. Starting the new pass in the same turn lets a region that is a little too slow for the tick
// run a little slower, rather than at half speed.
//
// Players tick once in every turn, wherever the pass is. Otherwise mining, using items and the like
// would slow down with the region.
public final class RegionTurn {

    // The turn a worker is running, or that the main thread runs a deferred tick for.
    private static final ThreadLocal<RegionTurn> CURRENT = new ThreadLocal<>();

    private final LevelRegionIndex index;
    private final Region region;
    private final RegionTickWork work;
    private final Set<Entity> players;
    private final Set<Entity> playersLeft;
    private final boolean playersFirst;
    // The slice of the new pass, -1 without one.
    private final long slice;
    // Left alone while the game is frozen.
    @Nullable private final RegionPass frozen;
    @Nullable private RegionPass current;
    @Nullable private RegionPass next;
    private boolean broadcastQueued;
    // Whether the rest of the last pass made something that the new pass does not have.
    private boolean newPassLacksSome;
    // What made something in the rest of the last pass, in a tick on the main thread.
    private final Set<Object> makers = new ReferenceOpenHashSet<>();

    // Without a new pass for a region that has to sit this server tick out. It never runs, and the
    // main thread ticks the players.
    RegionTurn(LevelRegionIndex index, Region region, RegionTickWork work,
               Set<Entity> players, @Nullable RegionPass carried, @Nullable RegionPass next) {
        this.index = index;
        this.region = region;
        this.work = work;
        this.players = players;
        this.playersLeft = new ReferenceLinkedOpenHashSet<>(players);
        boolean runsNormally = index.level().tickRateManager().runsNormally();
        this.frozen = runsNormally ? null : carried;
        this.current = runsNormally ? carried : null;
        this.next = next;
        this.slice = next == null ? -1L : region.sliceNumber();
        // A whole new pass gets to them in their usual place.
        this.playersFirst = this.current != null || region.tickDivisor() > 1;
    }

    RegionTickWork work() {
        return this.work;
    }

    Region region() {
        return this.region;
    }

    // A player, or something a player rides: its rider moves with it.
    static boolean isPlayer(Entity entity) {
        if (entity instanceof ServerPlayer) {
            return true;
        }
        if (entity.isVehicle()) {
            for (Entity passenger : entity.getIndirectPassengers()) {
                if (passenger instanceof ServerPlayer) {
                    return true;
                }
            }
        }
        return false;
    }

    // Only the main thread can add to the lists of a pass, since mods are told about a new entity or
    // block entity there.
    public static void madeBlockEntity() {
        RegionTurn turn = CURRENT.get();
        if (turn != null) {
            turn.newPassLacksSome = true;
        }
    }

    // Nothing has to keep in step with drops and mobs. Regions make them all the time, and would
    // lose half their speed.
    public static void madeEntity(Entity entity) {
        if (!(entity instanceof ItemEntity || entity instanceof ExperienceOrb
            || entity instanceof LivingEntity)) {
            madeBlockEntity();
        }
    }

    // A worker, for an entity or block entity that has to tick on the main thread.
    static void deferTick(Object ticked, Runnable tick) {
        RegionTurn turn = CURRENT.get();
        boolean inRest = turn != null && turn.next != null;
        DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.MOD_COMPATIBILITY,
            turn == null ? tick : () -> turn.tickOnMainThread(ticked, inRest, tick));
    }

    // The new pass was over before the rest of the last one made anything here. So whatever made
    // something waits for it, and sits the tick from the new pass out.
    private void tickOnMainThread(Object ticked, boolean inRest, Runnable tick) {
        if (!inRest && this.makers.remove(ticked)) {
            return;
        }
        this.newPassLacksSome = false;
        CURRENT.set(this);
        try {
            tick.run();
        } finally {
            CURRENT.remove();
        }
        if (inRest && this.newPassLacksSome) {
            this.makers.add(ticked);
        }
    }

    // Returns true once there is nothing left to do. After false it can be called again, on any
    // worker, to go on in the same turn.
    boolean run() {
        this.region.recordExecutionThread(Thread.currentThread().getName(),
            RegionWorkers.currentWorkerIndex());
        RegionThreadContext.enter(this.region, this.index.levelKey());
        CURRENT.set(this);
        try {
            RegionWorkers.useGameTime(this.work.gameTime());
            this.index.drainRegionWork(this.region);
            if (this.playersFirst) {
                tickPlayersLeft();
            }
            boolean finished = advance();
            if (!finished) {
                // The main thread may take the region back before it goes on.
                tickPlayersLeft();
            }
            return finished;
        } catch (RuntimeException | Error failure) {
            abandon();
            throw failure;
        } finally {
            RegionWorkers.useGameTime(RegionWorkers.LIVE);
            CURRENT.remove();
            RegionThreadContext.exit();
        }
    }

    private boolean advance() {
        while (true) {
            if (this.current == null) {
                if (this.next == null) {
                    return true;
                }
                this.current = this.next;
                this.next = null;
            }
            if (!this.current.advance(this::tickInPass, this.work.level())) {
                return false;
            }
            this.current.recordCost();
            this.current.end();
            this.current = null;
            if (this.next != null && this.newPassLacksSome) {
                // The next server tick brings another new pass, with everything in it.
                return true;
            }
            if (this.next != null && RegionWorkers.shouldStop()) {
                return false;
            }
        }
    }

    private void tickInPass(Entity entity) {
        if (this.players.isEmpty() || !this.players.contains(entity)
            || this.playersLeft.remove(entity)) {
            CompatibilityTicks.tickEntity(entity, this.work.entityTick());
        }
    }

    private void tickPlayersLeft() {
        RegionWorkers.useGameTime(this.work.gameTime());
        while (!this.playersLeft.isEmpty()) {
            Entity player = this.playersLeft.iterator().next();
            this.playersLeft.remove(player);
            if (!player.isRemoved()) {
                CompatibilityTicks.tickEntity(player, this.work.entityTick());
            }
        }
    }

    // Main thread, while the region is idle. There are some left only if no worker got to them, and
    // some of those may be in another region by now.
    void tickPlayersWithoutWorker(Predicate<Entity> stillHere) {
        this.playersLeft.removeIf(player -> !stillHere.test(player));
        tickPlayersLeft();
    }

    // The worker, before it lets go of the region for good in this turn.
    void broadcastIsQueued() {
        this.broadcastQueued = true;
    }

    // Main thread, while the region is idle. A region that was taken back while it waited for a
    // worker never got to the end of its turn, and players would not see what changed in it.
    void broadcastIfNotQueued() {
        if (!this.broadcastQueued) {
            this.broadcastQueued = true;
            this.work.chunks().finishRegion().accept(this.region);
        }
    }

    // Main thread, while the region is idle.
    boolean startedNewPass() {
        return this.next == null;
    }

    // Main thread, while the region is idle: the number of the slice whose pass has begun in this
    // turn, or -1.
    long begunSlice() {
        return startedNewPass() ? this.slice : -1L;
    }

    // Main thread, while the region is idle.
    boolean isUnfinished() {
        return this.frozen != null || this.current != null;
    }

    // Main thread, while the region is idle: ends this turn. The new pass is dropped if it never
    // began, because the next turn brings a fresh one.
    @Nullable
    RegionPass takeCarried() {
        RegionPass carried = this.frozen != null ? this.frozen : this.current;
        if (this.frozen != null && this.current != null) {
            this.current.end();
        } else if (this.current != null && !this.players.isEmpty()) {
            // Something a player rode may be on its own in the next turn. It has had its tick.
            this.current.keepEntities(entity ->
                !this.players.contains(entity) || this.playersLeft.contains(entity));
        }
        this.current = null;
        if (this.next != null) {
            this.next.end();
            this.next = null;
        }
        return carried;
    }

    private void abandon() {
        RegionPass carried = takeCarried();
        if (carried != null) {
            carried.end();
        }
    }
}
