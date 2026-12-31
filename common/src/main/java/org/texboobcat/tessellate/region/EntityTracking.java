package org.texboobcat.tessellate.region;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.objects.ObjectCollection;
import it.unimi.dsi.fastutil.objects.ReferenceLinkedOpenHashSet;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.projectile.ThrownTrident;
import org.slf4j.Logger;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.mixin.accessor.ServerEntityAccessor;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;

/**
 * Entity tracking of a level, shared with the workers while the main thread waits in
 * {@code ChunkMap.tick}. Not part of a region's tick, as players see entities of other regions.
 * Workers only note who starts or stops seeing what; the main thread applies it, where mods expect
 * their events. One worker sends all changes of an entity, so its packets stay in order.
 */
public final class EntityTracking {

    private static final Logger LOGGER = LogUtils.getLogger();

    // Smaller parts finish before a worker would wake up for them.
    public static final int SMALLEST_PART = 64;
    private static final int PARTS_PER_WORKER = 4;

    private record Pair(TrackedEntityMap.Tracked tracked, ServerPlayer player) {
    }

    // Null unless this thread only looks.
    private static final ThreadLocal<List<Pair>> NOTES = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> SENDING = ThreadLocal.withInitial(() -> false);
    private static final LongAdder LOOKS_BY_WORKERS = new LongAdder();
    private static final LongAdder SENDS_BY_WORKERS = new LongAdder();
    private static volatile boolean allowed = true;

    private final TrackedEntityMap map;
    private final ServerLevel level;
    // Main thread only from here.
    private final Set<ServerPlayer> moved = new ReferenceLinkedOpenHashSet<>();
    private final List<ServerEntity> senders = new ArrayList<>();
    // One per sender: other mods that wrap the call may have bound values to theirs.
    private final List<Operation<Void>> sends = new ArrayList<>();
    private boolean collecting;

    EntityTracking(TrackedEntityMap map, ServerLevel level) {
        this.map = map;
        this.level = level;
    }

    public static void disallow() {
        allowed = false;
    }

    private static boolean isOn() {
        return allowed && Config.parallelEntityTracking && RegionWorkers.isRunning();
    }

    /** Returns false if vanilla has to look right away. */
    public boolean lookLater(ServerPlayer player) {
        // The client ignores a camera entity it does not know, so spectators cannot wait.
        if (!isOn() || !this.map.isFollowed() || !this.level.getServer().isSameThread()
            || player.getCamera() != player || !isTrackedHere(player)) {
            return false;
        }
        this.moved.add(player);
        return true;
    }

    // Changing levels keeps the player object, and respawning keeps the connection.
    private boolean isTrackedHere(ServerPlayer player) {
        return !player.isRemoved() && player.level() == this.level && player.connection != null
            && this.map.get(player.getId()) instanceof TrackedEntityMap.Tracked own
            && own.tessellate$entity() == player;
    }

    void forget(ServerPlayer player) {
        this.moved.remove(player);
    }

    public void look() {
        if (this.moved.isEmpty()) {
            return;
        }
        List<ServerPlayer> players = new ArrayList<>(this.moved);
        this.moved.clear();
        players.removeIf(player -> !isTrackedHere(player));
        List<List<ServerPlayer>> parts = LevelScans.parts(players, 1,
            isOn() ? LevelScans.mostParts() * PARTS_PER_WORKER : 1);
        List<List<Pair>> notes = new ArrayList<>(parts.size());
        List<Runnable> tasks = new ArrayList<>(parts.size());
        for (List<ServerPlayer> part : parts) {
            List<Pair> found = new ArrayList<>();
            notes.add(found);
            tasks.add(() -> note(part, found));
        }
        if (LevelScans.run(tasks, 1)) {
            notes.forEach(found -> found.forEach(this::update));
        } else {
            players.forEach(player -> forEachPair(player, this.map.values(), this::update));
        }
    }

    private void note(List<ServerPlayer> players, List<Pair> found) {
        long started = PhaseStats.begin(PhaseStats.Phase.ENTITY_TRACKING);
        NOTES.set(found);
        try {
            for (ServerPlayer player : players) {
                ObjectCollection<Object> near = this.map.near(player);
                forEachPair(player, near == null ? this.map.values() : near, EntityTracking::look);
            }
        } finally {
            NOTES.remove();
            PhaseStats.end(PhaseStats.Phase.ENTITY_TRACKING, started);
        }
        if (RegionWorkers.isWorkerThread()) {
            LOOKS_BY_WORKERS.add(players.size());
        }
    }

    // The same pairs as in ChunkMap.move.
    private void forEachPair(ServerPlayer player, ObjectCollection<Object> entities,
                             Consumer<Pair> action) {
        for (Object entity : entities) {
            TrackedEntityMap.Tracked tracked = (TrackedEntityMap.Tracked) entity;
            if (tracked.tessellate$entity() == player) {
                this.level.players().forEach(other -> action.accept(new Pair(tracked, other)));
            } else {
                action.accept(new Pair(tracked, player));
            }
        }
    }

    // Calls vanilla's check, so that mods can change it. The set of viewers takes the notes.
    private static void look(Pair pair) {
        if (TrackedEntityMap.takesNotes(pair.tracked().tessellate$seenBy())
            && !MainThreadTypes.requiresEntity(pair.tracked().tessellate$entity().getType())) {
            pair.tracked().tessellate$updatePlayer(pair.player());
        } else {
            NOTES.get().add(pair);
        }
    }

    /** Returns true if the viewers must not change, as this thread only looks. */
    static boolean note(TrackedEntityMap.Tracked tracked, ServerPlayer player) {
        List<Pair> notes = NOTES.get();
        if (notes == null) {
            return false;
        }
        notes.add(new Pair(tracked, player));
        return true;
    }

    // A mod that was told about another pair may have removed either.
    private void update(Pair pair) {
        if (pair.tracked().tessellate$isTracked() && isTrackedHere(pair.player())) {
            try {
                pair.tracked().tessellate$updatePlayer(pair.player());
            } catch (RuntimeException failure) {
                // Vanilla looks while it handles a packet, where errors are only logged.
                LOGGER.error("tessellate: could not update whether {} sees {}, suppressing error",
                    pair.player(), pair.tracked().tessellate$entity(), failure);
            }
        }
    }

    public void beginSends() {
        this.collecting = isOn();
    }

    public void send(ServerEntity sender, Operation<Void> send) {
        if (this.collecting) {
            this.senders.add(sender);
            this.sends.add(send);
        } else {
            send.call(sender);
        }
    }

    private static boolean needsMainThread(ServerEntityAccessor sender) {
        Entity entity = sender.tessellate$entity();
        // Frames share the data of their map. Quark keeps all tridents in one map.
        if (entity instanceof ServerPlayer || entity instanceof ItemFrame
            || entity instanceof ThrownTrident || MainThreadTypes.requiresEntity(entity.getType())) {
            return true;
        }
        // sendChanges teleports players that got off.
        for (Entity passenger : sender.tessellate$lastPassengers()) {
            if (passenger instanceof ServerPlayer) {
                return true;
            }
        }
        return false;
    }

    public void endSends(boolean failed) {
        this.collecting = false;
        try {
            if (!failed) {
                sendAll();
            }
        } finally {
            this.senders.clear();
            this.sends.clear();
        }
    }

    private void sendAll() {
        int[] bounds = LevelScans.bounds(this.sends.size(), SMALLEST_PART,
            RegionWorkers.poolSize() * PARTS_PER_WORKER);
        if (bounds.length == 2) {
            for (int i = 0; i < bounds[1]; i++) {
                send(i);
            }
            return;
        }
        List<Runnable> tasks = new ArrayList<>(bounds.length - 1);
        List<IntList> left = new ArrayList<>(bounds.length - 1);
        for (int part = 0; part + 1 < bounds.length; part++) {
            int from = bounds[part];
            int to = bounds[part + 1];
            IntList forMainThread = new IntArrayList();
            left.add(forMainThread);
            tasks.add(() -> sendOnWorker(from, to, forMainThread));
        }
        // A failure is fatal, as in vanilla: the entity no longer knows what it had to send.
        RegionWorkers.runAllAndWait(tasks);
        left.forEach(part -> part.forEach(this::send));
    }

    private void sendOnWorker(int from, int to, IntList forMainThread) {
        long started = PhaseStats.begin(PhaseStats.Phase.ENTITY_TRACKING);
        SENDING.set(true);
        try {
            for (int i = from; i < to; i++) {
                // Slow on the main thread: it reads memory of every entity.
                if (needsMainThread((ServerEntityAccessor) this.senders.get(i))) {
                    forMainThread.add(i);
                } else {
                    send(i);
                }
            }
        } finally {
            SENDING.remove();
            PhaseStats.end(PhaseStats.Phase.ENTITY_TRACKING, started);
        }
        SENDS_BY_WORKERS.add(to - from - forMainThread.size());
    }

    private void send(int i) {
        ServerEntity sender = this.senders.get(i);
        int id = ((ServerEntityAccessor) sender).tessellate$entity().getId();
        // Mods can remove an entity when a player starts to see another one.
        if (this.map.get(id) instanceof TrackedEntityMap.Tracked now
            && now.tessellate$serverEntity() == sender) {
            this.sends.get(i).call(sender);
        }
    }

    public static boolean isSending() {
        return SENDING.get();
    }

    /** For tests. */
    public static long looksByWorkers() {
        return LOOKS_BY_WORKERS.sum();
    }

    /** For tests. */
    public static long sendsByWorkers() {
        return SENDS_BY_WORKERS.sum();
    }
}
