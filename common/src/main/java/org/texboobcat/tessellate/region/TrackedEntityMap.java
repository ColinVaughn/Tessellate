package org.texboobcat.tessellate.region;

import com.google.common.collect.Iterators;
import it.unimi.dsi.fastutil.objects.AbstractObjectCollection;
import it.unimi.dsi.fastutil.objects.ObjectCollection;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ObjectIterators;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerPlayerConnection;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;

import javax.annotation.Nullable;
import java.util.AbstractSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * {@code ChunkMap.entityMap}, extended to find the entities near a player.
 *
 * <p>An entity can only appear for a player who tracks its chunk, and vanilla updates all players
 * itself when an entity changes sections. So when a player moves, only entities nearby or already
 * seen need checking.
 */
public final class TrackedEntityMap extends ConcurrentInt2ObjectMap<Object> {

    // Implemented by ChunkMap.
    public interface Access {
        TrackedEntityMap tessellate$trackedEntities();
    }

    // Implemented by ChunkMap.TrackedEntity, which other classes cannot name.
    public interface Tracked {
        Entity tessellate$entity();

        ServerEntity tessellate$serverEntity();

        Set<ServerPlayerConnection> tessellate$seenBy();

        // Much faster than looking the entity up in the map.
        boolean tessellate$isTracked();

        void tessellate$setTracked(boolean tracked);

        void tessellate$updatePlayer(ServerPlayer player);
    }

    // Chunks whose entities players can see from elsewhere in the level.
    @FunctionalInterface
    public interface FarChunks {
        boolean contains(ServerLevel level, int chunkX, int chunkZ);
    }

    // Moving players still check all entities this often, for mods that show some from farther
    // away.
    private static final int FULL_LOOK_TICKS = 200;
    // How far a tracking view reaches beyond its view distance.
    private static final int VIEW_MARGIN = 2;

    private static volatile FarChunks farChunks = (level, chunkX, chunkZ) -> false;
    private static volatile boolean narrowing = true;

    private final TrackedEntityIndex<Object> index = new TrackedEntityIndex<>();
    private final FullLooks fullLooks = new FullLooks(FULL_LOOK_TICKS);
    private final ServerLevel level;
    // Whether vanilla's loop reports entity moves. If another mod replaces that loop, positions
    // here are unknown.
    private volatile boolean followed;
    private final LongAdder narrowed = new LongAdder();
    private final EntityTracking tracking;

    public TrackedEntityMap(ServerLevel level) {
        this.level = level;
        this.tracking = new EntityTracking(this, level);
    }

    public EntityTracking tracking() {
        return this.tracking;
    }

    boolean isFollowed() {
        return this.followed;
    }

    /** For mods with their own rules for who sees an entity. */
    public static void lookAtAllEntities() {
        narrowing = false;
    }

    /** Returns the previous value. */
    public static FarChunks setFarChunks(FarChunks chunks) {
        FarChunks before = farChunks;
        farChunks = chunks;
        return before;
    }

    @Override
    public Object put(int id, Object tracked) {
        ((Tracked) tracked).tessellate$setTracked(true);
        Object previous = super.put(id, tracked);
        if (previous != null && previous != tracked) {
            forget(previous);
        }
        ChunkPos chunk = ((Tracked) tracked).tessellate$entity().chunkPosition();
        moved(tracked, chunk.x, chunk.z);
        for (ServerPlayerConnection player : ((Tracked) tracked).tessellate$seenBy()) {
            this.index.see(player, tracked);
        }
        return previous;
    }

    @Override
    public Object remove(int id) {
        Object previous = super.remove(id);
        if (previous != null) {
            forget(previous);
        }
        return previous;
    }

    @Override
    public void clear() {
        values().forEach(this::forget);
        super.clear();
    }

    private void forget(Object tracked) {
        // Not while moved() is about to put it back.
        synchronized (this.index) {
            ((Tracked) tracked).tessellate$setTracked(false);
            this.index.remove(tracked);
        }
        if (((Tracked) tracked).tessellate$entity() instanceof ServerPlayer player) {
            this.tracking.forget(player);
            if (player.connection != null) {
                this.fullLooks.forget(player.connection);
            }
        }
    }

    /** Called from vanilla's entity loop when an entity changed sections. */
    public void followed(Object tracked, int chunkX, int chunkZ) {
        this.followed = true;
        moved(tracked, chunkX, chunkZ);
    }

    public void moved(Object tracked, int chunkX, int chunkZ) {
        boolean far = farChunks.contains(this.level, chunkX, chunkZ);
        synchronized (this.index) {
            // Mods can remove an entity while a player starts to see it.
            if (!((Tracked) tracked).tessellate$isTracked()) {
                return;
            }
            if (far) {
                this.index.putEverywhere(tracked);
            } else {
                this.index.put(tracked, chunkX, chunkZ);
            }
        }
    }

    /** Null if all entities have to be checked. */
    @Nullable
    public ObjectCollection<Object> near(ServerPlayer player) {
        // Spectators and some mods view through a camera somewhere else.
        Object own = get(player.getId());
        if (!narrowing || !this.followed || own == null || player.connection == null
            || player.getCamera() != player
            || !(player.getChunkTrackingView() instanceof ChunkTrackingView.Positioned view)
            || this.fullLooks.isDue(player.connection, player.server.getTickCount())) {
            return null;
        }
        this.narrowed.increment();
        return new StillTracked(this.index.near(player.connection, own, view.center().x,
            view.center().z, view.viewDistance() + VIEW_MARGIN));
    }

    /** How many looks were narrowed. For tests. */
    public long narrowed() {
        return this.narrowed.sum();
    }

    /** Null if all entities have to be checked. */
    @Nullable
    public ObjectCollection<Object> near(List<ServerPlayer> players) {
        ObjectOpenHashSet<Object> all = new ObjectOpenHashSet<>();
        for (ServerPlayer player : players) {
            ObjectCollection<Object> near = near(player);
            if (near == null) {
                return null;
            }
            all.addAll(near);
        }
        return new StillTracked(all);
    }

    // Skips entities removed after the search.
    private static final class StillTracked extends AbstractObjectCollection<Object> {
        private final ObjectCollection<Object> found;

        private StillTracked(ObjectCollection<Object> found) {
            this.found = found;
        }

        @Override
        public ObjectIterator<Object> iterator() {
            return ObjectIterators.asObjectIterator(Iterators.filter(this.found.iterator(),
                tracked -> ((Tracked) tracked).tessellate$isTracked()));
        }

        @Override
        public int size() {
            return Iterators.size(iterator());
        }
    }

    /** The players that see the entity. Regions read it while the main thread changes it. */
    public Set<ServerPlayerConnection> newSeenBy(Object tracked) {
        return new SeenBy(tracked);
    }

    /** Whether a set of viewers can be asked without changing it. See {@link EntityTracking}. */
    static boolean takesNotes(Set<ServerPlayerConnection> seenBy) {
        return seenBy instanceof SeenBy;
    }

    private final class SeenBy extends AbstractSet<ServerPlayerConnection> {
        private final Object tracked;
        private final Set<ServerPlayerConnection> players = ConcurrentHashMap.newKeySet();

        private SeenBy(Object tracked) {
            this.tracked = tracked;
        }

        @Override
        public boolean add(ServerPlayerConnection player) {
            if (this.players.contains(player)
                || EntityTracking.note((Tracked) this.tracked, player.getPlayer())) {
                return false;
            }
            // Atomic, as the main thread and a region can do this at once.
            synchronized (index) {
                index.see(player, this.tracked);
                return this.players.add(player);
            }
        }

        @Override
        public boolean remove(Object player) {
            if (!this.players.contains(player) || player instanceof ServerPlayerConnection viewer
                && EntityTracking.note((Tracked) this.tracked, viewer.getPlayer())) {
                return false;
            }
            synchronized (index) {
                index.unsee(player, this.tracked);
                return this.players.remove(player);
            }
        }

        @Override
        public boolean contains(Object player) {
            return this.players.contains(player);
        }

        @Override
        public boolean isEmpty() {
            return this.players.isEmpty();
        }

        @Override
        public int size() {
            return this.players.size();
        }

        @Override
        public Iterator<ServerPlayerConnection> iterator() {
            Iterator<ServerPlayerConnection> each = this.players.iterator();
            return new Iterator<>() {
                private ServerPlayerConnection last;

                @Override
                public boolean hasNext() {
                    return each.hasNext();
                }

                @Override
                public ServerPlayerConnection next() {
                    this.last = each.next();
                    return this.last;
                }

                @Override
                public void remove() {
                    SeenBy.this.remove(this.last);
                }
            };
        }
    }
}
