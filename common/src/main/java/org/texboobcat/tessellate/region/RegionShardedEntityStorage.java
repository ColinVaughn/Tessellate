package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.longs.Long2ObjectFunction;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSortedSet;
import it.unimi.dsi.fastutil.objects.AbstractObjectCollection;
import it.unimi.dsi.fastutil.objects.AbstractObjectSet;
import it.unimi.dsi.fastutil.objects.ObjectCollection;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ObjectIterators;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import net.minecraft.core.SectionPos;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.entity.Visibility;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.guard.Ownership;
import org.texboobcat.tessellate.mixin.accessor.EntitySectionStorageAccessor;

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.stream.LongStream;
import java.util.stream.Stream;

// Entity section storage split into one shard per cell, so that two region threads never touch the
// same container.
//
// Sharded by cell and not by region: a cell belongs to at most one region, so regions can merge and
// split without moving entries between shards.
//
// Each shard is a plain EntitySectionStorage, so queries keep vanilla's behavior and Lithium's
// entity/fast_retrieval mixin still applies to them.
//
// Overrides every method that uses the inherited sections and sectionIds, which stay empty. Mods
// read the sections field directly, so it holds a ShardedSectionView.
public final class RegionShardedEntityStorage<T extends EntityAccess> extends EntitySectionStorage<T> {

    private static final double TALL = 1024.0;

    private final Class<T> entityClass;
    private final Long2ObjectFunction<Visibility> initialVisibility;
    private final int sectionShift;

    // Copy-on-write, so routing a key takes no lock. Written only when a cell gets its first entity
    // section or loses its last.
    private volatile Long2ObjectMap<EntitySectionStorage<T>> shards = new Long2ObjectOpenHashMap<>();

    private final Object shardLock = new Object();

    // Bound at level load, as the entity manager's constructor makes this storage before the level
    // is complete. Volatile, because workers may already be reading.
    private volatile LevelRegionIndex index;

    public void bindIndex(LevelRegionIndex index) {
        this.index = index;
    }

    public void leaseSection(long sectionKey) {
        LevelRegionIndex bound = this.index;
        if (bound != null && Config.asyncRegionLoops
            && org.texboobcat.tessellate.guard.RegionThreadContext.onMainThread()) {
            SectionLeases.leaseWithinReach(bound, this.cellOfSection(sectionKey));
        }
    }

    // For saving a chunk or changing its status. Neither edits a section, and removing one takes
    // its own lease.
    public void leaseChunk(long chunkPos) {
        LevelRegionIndex bound = this.index;
        if (bound != null && Config.asyncRegionLoops
            && org.texboobcat.tessellate.guard.RegionThreadContext.onMainThread()) {
            SectionLeases.leaseNeighbours(bound, this.cellOfChunk(chunkPos));
        }
    }

    /**
     * Main thread: entities in the chunk no longer tick. Usually the chunk map says so too, but a
     * mod can keep chunks of its own that only the entity manager is told about.
     */
    public void chunkStoppedTicking(long chunkPos) {
        LevelRegionIndex bound = this.index;
        if (bound != null && Config.regionsEnabled
            && org.texboobcat.tessellate.guard.RegionThreadContext.onMainThread()) {
            bound.onChunkStatusChange(chunkPos, false);
        }
    }

    public RegionShardedEntityStorage(Class<T> entityClass,
                                      Long2ObjectFunction<Visibility> initialVisibility,
                                      int sectionShift) {
        super(entityClass, initialVisibility);
        this.entityClass = entityClass;
        this.initialVisibility = initialVisibility;
        this.sectionShift = sectionShift;
        // The inherited map must stay readable for code that reads the field rather than calling a
        // method. Installed last, so the view never sees a half-built object.
        accessorOf(this).tessellate$setSections(new ShardedSectionView());
        synchronized (LIVE) {
            LIVE.add(this);
        }
    }

    // For /tessellate regions. Weak, so that it does not keep an unloaded level in memory.
    private static final java.util.Set<RegionShardedEntityStorage<?>> LIVE =
        java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    public static int liveInstances() {
        synchronized (LIVE) {
            return LIVE.size();
        }
    }

    public static int totalShards() {
        synchronized (LIVE) {
            int total = 0;
            for (RegionShardedEntityStorage<?> storage : LIVE) {
                total += storage.shardCount();
            }
            return total;
        }
    }

    public int shardCount() {
        return this.shards.size();
    }


    // EntitySectionStorage only implements the accessor once Mixin has applied it, and
    // this class is final, so the cast has to go through the non-final superclass type.
    private static EntitySectionStorageAccessor accessorOf(EntitySectionStorage<?> storage) {
        return (EntitySectionStorageAccessor) storage;
    }

    // Section x/z are chunk coordinates, so the cell is a pure function of the key.
    private long cellOfSection(long sectionKey) {
        return RegionSectionPos.pack(
            RegionShardBounds.cellCoord(SectionPos.x(sectionKey), this.sectionShift),
            RegionShardBounds.cellCoord(SectionPos.z(sectionKey), this.sectionShift));
    }

    private long cellOfChunk(long chunkPos) {
        return RegionSectionPos.fromChunk(ChunkPos.getX(chunkPos), ChunkPos.getZ(chunkPos),
            this.sectionShift);
    }

    @Nullable
    private EntitySectionStorage<T> shardIfPresent(long cell) {
        return this.shards.get(cell);
    }

    private EntitySectionStorage<T> shardFor(long cell) {
        EntitySectionStorage<T> existing = this.shards.get(cell);
        if (existing != null) {
            return existing;
        }
        synchronized (this.shardLock) {
            EntitySectionStorage<T> recheck = this.shards.get(cell);
            if (recheck != null) {
                return recheck;
            }
            EntitySectionStorage<T> created =
                new EntitySectionStorage<>(this.entityClass, this.initialVisibility);
            Long2ObjectOpenHashMap<EntitySectionStorage<T>> copy =
                new Long2ObjectOpenHashMap<>(this.shards);
            copy.put(cell, created);
            this.shards = copy;
            return created;
        }
    }

    @Override
    public EntitySection<T> getOrCreateSection(long sectionPos) {
        long cell = this.cellOfSection(sectionPos);
        assertWritable(cell);
        return this.shardFor(cell).getOrCreateSection(sectionPos);
    }

    // Reads are not checked: they may cross into the shared buffer between regions, and are the
    // hottest path in the game.
    private void assertWritable(long cell) {
        LevelRegionIndex bound = this.index;
        if (bound != null && Config.asyncRegionLoops
            && org.texboobcat.tessellate.guard.RegionThreadContext.onMainThread()) {
            SectionLeases.leaseWithinReach(bound, cell);
        }
        if (!Config.assertShardOwnership) {
            return;
        }
        // A worker writing outside its own region, and the main thread writing into a region that
        // is still ticking, are the two halves of the same rule.
        Ownership.checkRegionCell(cell, RegionTracker.violations(), Config.strictGuard);
        if (bound != null) {
            bound.assertCellNotInFlight(cell);
        }
    }

    @Nullable
    @Override
    public EntitySection<T> getSection(long sectionPos) {
        EntitySectionStorage<T> shard = this.shardIfPresent(this.cellOfSection(sectionPos));
        return shard == null ? null : shard.getSection(sectionPos);
    }

    @Override
    public void remove(long sectionId) {
        long cell = this.cellOfSection(sectionId);
        assertWritable(cell);
        EntitySectionStorage<T> shard = this.shardIfPresent(cell);
        if (shard == null) {
            return;
        }
        shard.remove(sectionId);
        if (shard.count() == 0) {
            this.dropEmptyShard(cell, shard);
        }
    }

    // Remove empty shards so exploration does not leave permanent scan overhead.
    private void dropEmptyShard(long cell, EntitySectionStorage<T> shard) {
        synchronized (this.shardLock) {
            EntitySectionStorage<T> current = this.shards.get(cell);
            // Re-check under the lock: the shard may have been replaced, or refilled, since.
            if (current != shard || current.count() != 0) {
                return;
            }
            Long2ObjectOpenHashMap<EntitySectionStorage<T>> copy =
                new Long2ObjectOpenHashMap<>(this.shards);
            copy.remove(cell);
            this.shards = copy;
        }
    }

    // A chunk lies entirely inside one cell, so both chunk queries route to a single shard.

    @Override
    public LongStream getExistingSectionPositionsInChunk(long pos) {
        EntitySectionStorage<T> shard = this.shardIfPresent(this.cellOfChunk(pos));
        return shard == null ? LongStream.empty() : shard.getExistingSectionPositionsInChunk(pos);
    }

    @Override
    public Stream<EntitySection<T>> getExistingSectionsInChunk(long pos) {
        EntitySectionStorage<T> shard = this.shardIfPresent(this.cellOfChunk(pos));
        return shard == null ? Stream.empty() : shard.getExistingSectionsInChunk(pos);
    }

    // Shards are chosen with the margins vanilla adds to the box, or a section just outside the box
    // would be missed. Each shard then adds them itself, so the sections visited are vanilla's.
    @Override
    public void forEachAccessibleNonEmptySection(AABB boundingBox,
                                                 AbortableIterationConsumer<EntitySection<T>> consumer) {
        int minCellX = RegionShardBounds.minCell(boundingBox.minX, this.sectionShift);
        int maxCellX = RegionShardBounds.maxCell(boundingBox.maxX, this.sectionShift);
        int minCellZ = RegionShardBounds.minCell(boundingBox.minZ, this.sectionShift);
        int maxCellZ = RegionShardBounds.maxCell(boundingBox.maxZ, this.sectionShift);
        SectionLeases.lease(this.index, minCellX, maxCellX, minCellZ, maxCellZ);
        // Read after the lease: a region finishing its tick can still have added a shard.
        Long2ObjectMap<EntitySectionStorage<T>> current = this.shards;
        if (current.isEmpty()) {
            return;
        }
        SectionLeases.Access access = this.access(current, minCellX, maxCellX, minCellZ, maxCellZ);
        if (access == SectionLeases.Access.SHARED && this.searchCopies(boundingBox, consumer)) {
            return;
        }
        boolean allOwn = access == SectionLeases.Access.OWN;

        // The overwhelmingly common case is a single entity's collision box, which lands inside one
        // cell. Handle it without allocating the abort tracker, since this is the hottest read path
        // in the game.
        if (minCellX == maxCellX && minCellZ == maxCellZ) {
            EntitySectionStorage<T> shard = current.get(RegionSectionPos.pack(minCellX, minCellZ));
            if (shard != null) {
                this.search(shard, boundingBox,
                    allOwn ? consumer : this.ofCopies(consumer));
            }
            return;
        }

        AbortTracker<T> tracker = new AbortTracker<>(consumer, allOwn);
        long cellsInBox = (long) (maxCellX - minCellX + 1) * (maxCellZ - minCellZ + 1);
        // Sorting the shard keys costs about as much as probing ten to fifteen cells per shard, so
        // only a box far wider than the loaded world (a selector with a huge dx/dz) switches to
        // visiting just the shards that exist, in the same order.
        if (cellsInBox > 16L * current.size()) {
            visitExistingShards(current, boundingBox, minCellX, maxCellX, minCellZ, maxCellZ,
                tracker);
        } else {
            visitCellRange(current, boundingBox, minCellX, maxCellX, minCellZ, maxCellZ,
                tracker);
        }
    }

    // What this thread may do with the sections in these cells, all in all. See SectionLeases.
    private SectionLeases.Access access(Long2ObjectMap<EntitySectionStorage<T>> current,
                             int minCellX, int maxCellX, int minCellZ, int maxCellZ) {
        LevelRegionIndex bound = this.index;
        Region own = bound != null && RegionWorkers.isWorkerThread()
            ? org.texboobcat.tessellate.guard.RegionThreadContext.current() : null;
        if (own == null) {
            return SectionLeases.Access.OWN;
        }
        long cellsInBox = (maxCellX - minCellX + 1L) * (maxCellZ - minCellZ + 1L);
        return cellsInBox > current.size()
            ? accessToShards(current, bound.regionizer(), own, minCellX, maxCellX,
                minCellZ, maxCellZ)
            : accessToCells(current, bound.regionizer(), own, minCellX, maxCellX,
                minCellZ, maxCellZ);
    }

    private SectionLeases.Access accessToShards(Long2ObjectMap<EntitySectionStorage<T>> current,
                                                Regionizer regions, Region own,
                                                int minCellX, int maxCellX,
                                                int minCellZ, int maxCellZ) {
        int reach = SectionLeases.reach(this.sectionShift);
        SectionLeases.Access all = SectionLeases.Access.OWN;
        LongIterator cells = current.keySet().iterator();
        while (all != SectionLeases.Access.SHARED && cells.hasNext()) {
            long cell = cells.nextLong();
            if (RegionSectionPos.isWithin(cell, minCellX, maxCellX, minCellZ, maxCellZ)) {
                all = all.and(SectionLeases.access(regions, own, cell, reach));
            }
        }
        return all;
    }

    private SectionLeases.Access accessToCells(Long2ObjectMap<EntitySectionStorage<T>> current,
                                               Regionizer regions, Region own,
                                               int minCellX, int maxCellX,
                                               int minCellZ, int maxCellZ) {
        int reach = SectionLeases.reach(this.sectionShift);
        SectionLeases.Access all = SectionLeases.Access.OWN;
        for (int x = minCellX; x <= maxCellX; x++) {
            for (int z = minCellZ; z <= maxCellZ; z++) {
                long cell = RegionSectionPos.pack(x, z);
                if (current.containsKey(cell)) {
                    all = all.and(SectionLeases.access(regions, own, cell, reach));
                    if (all == SectionLeases.Access.SHARED) {
                        return all;
                    }
                }
            }
        }
        return all;
    }

    // On the worker of a region.
    private boolean isOwn(long cell) {
        return SectionLeases.access(this.index.regionizer(),
            org.texboobcat.tessellate.guard.RegionThreadContext.current(), cell,
            SectionLeases.reach(this.sectionShift)) == SectionLeases.Access.OWN;
    }

    private AbortableIterationConsumer<EntitySection<T>> ofCopies(
            AbortableIterationConsumer<EntitySection<T>> consumer) {
        return section -> consumer.accept(this.copyOf(section));
    }

    private EntitySection<T> copyOf(EntitySection<T> section) {
        EntitySection<T> copy = new EntitySection<>(this.entityClass, section.getStatus());
        section.getEntities().forEach(copy::add);
        return copy;
    }

    // Copies of the sections, which the main thread makes. False if it cannot.
    private boolean searchCopies(AABB box, AbortableIterationConsumer<EntitySection<T>> consumer) {
        List<EntitySection<T>> copies = MainThreadCalls.ask(() -> {
            List<EntitySection<T>> found = new ArrayList<>();
            this.forEachAccessibleNonEmptySection(box, section -> {
                found.add(this.copyOf(section));
                return AbortableIterationConsumer.Continuation.CONTINUE;
            });
            return found;
        });
        if (copies == null) {
            return false;
        }
        for (EntitySection<T> copy : copies) {
            if (consumer.accept(copy).shouldAbort()) {
                break;
            }
        }
        return true;
    }

    private void visitCellRange(Long2ObjectMap<EntitySectionStorage<T>> current,
                                AABB boundingBox, int minCellX, int maxCellX,
                                int minCellZ, int maxCellZ, AbortTracker<T> tracker) {
        for (int cellX = minCellX; cellX <= maxCellX; cellX++) {
            for (int cellZ = minCellZ; cellZ <= maxCellZ; cellZ++) {
                EntitySectionStorage<T> shard = current.get(RegionSectionPos.pack(cellX, cellZ));
                if (shard != null && visitShard(shard, cellX, cellZ, boundingBox, tracker)) {
                    return;
                }
            }
        }
    }

    private void visitExistingShards(Long2ObjectMap<EntitySectionStorage<T>> current,
                                     AABB boundingBox, int minCellX, int maxCellX,
                                     int minCellZ, int maxCellZ, AbortTracker<T> tracker) {
        long[] cells = current.keySet().toLongArray();
        int count = 0;
        for (long cell : cells) {
            if (RegionSectionPos.isWithin(cell, minCellX, maxCellX, minCellZ, maxCellZ)) {
                cells[count++] = cell;
            }
        }
        long[] inBox = java.util.Arrays.copyOf(cells, count);
        it.unimi.dsi.fastutil.longs.LongArrays.quickSort(inBox, (a, b) -> {
            int byX = Integer.compare(RegionSectionPos.x(a), RegionSectionPos.x(b));
            return byX != 0 ? byX : Integer.compare(RegionSectionPos.z(a), RegionSectionPos.z(b));
        });
        for (long cell : inBox) {
            if (visitShard(current.get(cell), RegionSectionPos.x(cell), RegionSectionPos.z(cell),
                boundingBox, tracker)) {
                return;
            }
        }
    }

    private boolean visitShard(EntitySectionStorage<T> shard, int cellX, int cellZ,
                               AABB boundingBox, AbortTracker<T> tracker) {
        // Limit the traversal, not the entity filter: the caller's consumer still holds
        // the original box. Besides avoiding repeated out-of-shard AVL walks, this lets
        // Lithium's direct-section path see the shard-sized range it can optimize.
        AABB shardBox = new AABB(
            Math.max(boundingBox.minX,
                RegionShardBounds.minQueryBlock(cellX, this.sectionShift)),
            boundingBox.minY,
            Math.max(boundingBox.minZ,
                RegionShardBounds.minQueryBlock(cellZ, this.sectionShift)),
            Math.min(boundingBox.maxX,
                RegionShardBounds.maxQueryBlock(cellX, this.sectionShift)),
            boundingBox.maxY,
            Math.min(boundingBox.maxZ,
                RegionShardBounds.maxQueryBlock(cellZ, this.sectionShift)));
        this.search(shard, shardBox,
            tracker.allOwn || this.isOwn(RegionSectionPos.pack(cellX, cellZ))
                ? tracker : this.ofCopies(tracker));
        return tracker.aborted;
    }

    // Lithium looks up every section height in the box, whether it exists or not. Around an
    // extremely fast entity those are millions, and past the range of a section key it finds the
    // same sections again. Tall boxes use vanilla's search instead.
    private void search(EntitySectionStorage<T> shard, AABB box,
                        AbortableIterationConsumer<EntitySection<T>> consumer) {
        if (box.maxY - box.minY <= TALL) {
            shard.forEachAccessibleNonEmptySection(box, consumer);
            return;
        }
        SectionBox sections = SectionBox.around(box);
        LongSortedSet ids = accessorOf(shard).tessellate$getSectionIds();
        for (int x = sections.minX(); x <= sections.maxX(); x++) {
            LongIterator inColumn = ids.subSet(SectionPos.asLong(x, 0, 0),
                SectionPos.asLong(x, -1, -1) + 1L).iterator();
            while (inColumn.hasNext()) {
                long id = inColumn.nextLong();
                if (sections.contains(SectionPos.y(id), SectionPos.z(id))
                        && !goOn(shard.getSection(id), consumer)) {
                    return;
                }
            }
        }
    }

    private static <T extends EntityAccess> boolean goOn(@Nullable EntitySection<T> section,
            AbortableIterationConsumer<EntitySection<T>> consumer) {
        return section == null || section.isEmpty() || !section.getStatus().isAccessible()
            || !consumer.accept(section).shouldAbort();
    }

    // The sections vanilla searches for entities touching a box.
    private record SectionBox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {

        static SectionBox around(AABB box) {
            return new SectionBox(SectionPos.posToSectionCoord(box.minX - 2.0),
                SectionPos.posToSectionCoord(box.minY - 4.0),
                SectionPos.posToSectionCoord(box.minZ - 2.0),
                SectionPos.posToSectionCoord(box.maxX + 2.0),
                SectionPos.posToSectionCoord(box.maxY),
                SectionPos.posToSectionCoord(box.maxZ + 2.0));
        }

        boolean contains(int y, int z) {
            return y >= this.minY && y <= this.maxY && z >= this.minZ && z <= this.maxZ;
        }
    }

    // When the consumer aborts, a shard stops only its own traversal, so the remaining shards have
    // to be skipped here.
    private static final class AbortTracker<T extends EntityAccess>
        implements AbortableIterationConsumer<EntitySection<T>> {

        private final AbortableIterationConsumer<EntitySection<T>> delegate;
        // Whether this thread may do anything with all the sections in the box.
        final boolean allOwn;
        boolean aborted;

        AbortTracker(AbortableIterationConsumer<EntitySection<T>> delegate, boolean allOwn) {
            this.delegate = delegate;
            this.allOwn = allOwn;
        }

        @Override
        public Continuation accept(EntitySection<T> section) {
            Continuation continuation = this.delegate.accept(section);
            if (continuation.shouldAbort()) {
                this.aborted = true;
            }
            return continuation;
        }
    }

    @Override
    public LongSet getAllChunksWithExistingSections() {
        LongSet all = new LongOpenHashSet();
        for (EntitySectionStorage<T> shard : this.shards.values()) {
            all.addAll(shard.getAllChunksWithExistingSections());
        }
        return all;
    }

    @Override
    public int count() {
        int total = 0;
        for (EntitySectionStorage<T> shard : this.shards.values()) {
            total += shard.count();
        }
        return total;
    }

    @SuppressWarnings("unchecked")
    private Long2ObjectMap<EntitySection<T>> sectionsOf(EntitySectionStorage<T> shard) {
        return (Long2ObjectMap<EntitySection<T>>) (Long2ObjectMap<?>)
            accessorOf(shard).tessellate$getSections();
    }

    // Read-only view of every shard's sections for mods that read the inherited field: Lithium
    // counts mobs for the spawn cap in it, and with an empty map spawning would never stop. Writes
    // throw, so that a mod that changes the field fails visibly.
    private final class ShardedSectionView extends it.unimi.dsi.fastutil.longs.AbstractLong2ObjectMap<EntitySection<T>> {

        @Override
        public EntitySection<T> get(long key) {
            return RegionShardedEntityStorage.this.getSection(key);
        }

        @Override
        public boolean containsKey(long key) {
            return RegionShardedEntityStorage.this.getSection(key) != null;
        }

        @Override
        public int size() {
            return RegionShardedEntityStorage.this.count();
        }

        @Override
        public ObjectCollection<EntitySection<T>> values() {
            return new AbstractObjectCollection<EntitySection<T>>() {
                @Override
                public ObjectIterator<EntitySection<T>> iterator() {
                    return chain(shard -> sectionsOf(shard).values().iterator());
                }

                @Override
                public int size() {
                    return RegionShardedEntityStorage.this.count();
                }
            };
        }

        @Override
        public ObjectSet<Entry<EntitySection<T>>> long2ObjectEntrySet() {
            return new AbstractObjectSet<Entry<EntitySection<T>>>() {
                @Override
                public ObjectIterator<Entry<EntitySection<T>>> iterator() {
                    return chain(shard -> sectionsOf(shard).long2ObjectEntrySet().iterator());
                }

                @Override
                public int size() {
                    return RegionShardedEntityStorage.this.count();
                }
            };
        }

        @Override
        public EntitySection<T> put(long key, EntitySection<T> value) {
            throw new UnsupportedOperationException(
                "tessellate: entity sections are sharded; write through EntitySectionStorage instead "
                    + "of the sections field");
        }

        @Override
        public EntitySection<T> remove(long key) {
            throw new UnsupportedOperationException(
                "tessellate: entity sections are sharded; write through EntitySectionStorage instead "
                    + "of the sections field");
        }
    }

    // Lazily concatenates one iterator per shard, so a full scan allocates almost nothing.
    private <E> ObjectIterator<E> chain(java.util.function.Function<EntitySectionStorage<T>, ObjectIterator<E>> open) {
        ObjectIterator<EntitySectionStorage<T>> shardIterator = this.shards.values().iterator();
        return new ObjectIterator<>() {
            private ObjectIterator<E> current = ObjectIterators.emptyIterator();

            @Override
            public boolean hasNext() {
                while (!this.current.hasNext()) {
                    if (!shardIterator.hasNext()) {
                        return false;
                    }
                    this.current = open.apply(shardIterator.next());
                }
                return true;
            }

            @Override
            public E next() {
                if (!this.hasNext()) {
                    throw new NoSuchElementException();
                }
                return this.current.next();
            }
        };
    }
}
