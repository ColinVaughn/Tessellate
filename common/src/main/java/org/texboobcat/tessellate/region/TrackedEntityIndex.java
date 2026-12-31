package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectList;
import it.unimi.dsi.fastutil.objects.Reference2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Set;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Finds the tracked entities that a player's move can affect. Vanilla checks every tracked entity
 * of the level each time a player moves, which costs players times entities.
 *
 * <p>A viewer is a player's connection. An entity's position is the one last passed to
 * {@link #put}.
 */
public final class TrackedEntityIndex<T> {

    // Cells of 4 by 4 chunks.
    private static final int SHIFT = 2;
    private static final long NONE = Long.MIN_VALUE;
    private static final long EVERYWHERE = Long.MIN_VALUE + 1;

    // Workers search for several players at once.
    private final ReadWriteLock lock = new ReentrantReadWriteLock();
    private final Long2ObjectOpenHashMap<Set<T>> cells = new Long2ObjectOpenHashMap<>();
    private final Reference2LongOpenHashMap<T> cellOf = new Reference2LongOpenHashMap<>();
    private final Reference2ObjectOpenHashMap<Object, Set<T>> seen =
        new Reference2ObjectOpenHashMap<>();

    public TrackedEntityIndex() {
        this.cellOf.defaultReturnValue(NONE);
    }

    public void put(T entity, int chunkX, int chunkZ) {
        this.lock.writeLock().lock();
        try {
            move(entity, RegionSectionPos.pack(chunkX >> SHIFT, chunkZ >> SHIFT));
        } finally {
            this.lock.writeLock().unlock();
        }
    }

    public void putEverywhere(T entity) {
        this.lock.writeLock().lock();
        try {
            move(entity, EVERYWHERE);
        } finally {
            this.lock.writeLock().unlock();
        }
    }

    private void move(T entity, long cell) {
        long before = this.cellOf.put(entity, cell);
        if (before != cell) {
            leave(entity, before);
            this.cells.computeIfAbsent(cell, ignored -> new ReferenceOpenHashSet<>()).add(entity);
        }
    }

    private void leave(T entity, long cell) {
        Set<T> members = this.cells.get(cell);
        if (members != null && members.remove(entity) && members.isEmpty()) {
            this.cells.remove(cell);
        }
    }

    public void remove(T entity) {
        this.lock.writeLock().lock();
        try {
            leave(entity, this.cellOf.removeLong(entity));
            this.seen.values().removeIf(entities -> entities.remove(entity) && entities.isEmpty());
        } finally {
            this.lock.writeLock().unlock();
        }
    }

    public void see(Object viewer, T entity) {
        this.lock.writeLock().lock();
        try {
            if (this.cellOf.containsKey(entity)) {
                this.seen.computeIfAbsent(viewer, ignored -> new ReferenceOpenHashSet<>()).add(entity);
            }
        } finally {
            this.lock.writeLock().unlock();
        }
    }

    public void unsee(Object viewer, T entity) {
        this.lock.writeLock().lock();
        try {
            Set<T> entities = this.seen.get(viewer);
            if (entities != null && entities.remove(entity) && entities.isEmpty()) {
                this.seen.remove(viewer);
            }
        } finally {
            this.lock.writeLock().unlock();
        }
    }

    /**
     * The entities within the radius, those seen from everywhere, those the viewer already sees and
     * may have to lose, and {@code own}. May include others from nearby, but no duplicates.
     */
    public ObjectList<T> near(Object viewer, @Nullable T own, int chunkX, int chunkZ,
                              int radius) {
        this.lock.readLock().lock();
        try {
            return find(viewer, own, chunkX, chunkZ, radius);
        } finally {
            this.lock.readLock().unlock();
        }
    }

    private ObjectList<T> find(Object viewer, @Nullable T own, int chunkX, int chunkZ, int radius) {
        int fromX = chunkX - radius >> SHIFT;
        int toX = chunkX + radius >> SHIFT;
        int fromZ = chunkZ - radius >> SHIFT;
        int toZ = chunkZ + radius >> SHIFT;
        ObjectList<T> near = new ObjectArrayList<>();
        for (int x = fromX; x <= toX; x++) {
            for (int z = fromZ; z <= toZ; z++) {
                addAll(near, this.cells.get(RegionSectionPos.pack(x, z)));
            }
        }
        addAll(near, this.cells.get(EVERYWHERE));
        for (T entity : this.seen.getOrDefault(viewer, Set.of())) {
            if (isOutside(entity, fromX, toX, fromZ, toZ)) {
                near.add(entity);
            }
        }
        if (own != null && isOutside(own, fromX, toX, fromZ, toZ)) {
            near.add(own);
        }
        return near;
    }

    private boolean isOutside(T entity, int fromX, int toX, int fromZ, int toZ) {
        long cell = this.cellOf.getLong(entity);
        return cell != EVERYWHERE && !RegionSectionPos.isWithin(cell, fromX, toX, fromZ, toZ);
    }

    private static <T> void addAll(List<T> near, Set<T> members) {
        if (members != null) {
            near.addAll(members);
        }
    }

    // For tests.
    boolean isEmpty() {
        return this.cells.isEmpty() && this.cellOf.isEmpty() && this.seen.isEmpty();
    }
}
