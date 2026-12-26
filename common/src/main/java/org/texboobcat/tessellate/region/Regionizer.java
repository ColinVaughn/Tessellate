package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntLists;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

// Regions are connected components of ticking sections under Chebyshev distance <= mergeRadius,
// so distinct regions are always more than mergeRadius sections apart. With shift 2 and radius
// 2 that guarantees a 128-block buffer, wider than mob target scans, pathfinding range and
// neighbor-update propagation.
public final class Regionizer {

    private final int sectionShift;
    private final int mergeRadius;
    private final RegionizerListener listener;

    // Only update() and the listener callbacks it fires touch this map.
    private final Long2ObjectMap<Region> sectionToRegion = new Long2ObjectOpenHashMap<>();
    // Async workers from an earlier tick can still look up owners while update() rewrites the
    // working map, and a fastutil map is unsafe to read mid-rehash, so other threads read this
    // copy, republished after every update().
    private volatile Long2ObjectMap<Region> publishedSections = new Long2ObjectOpenHashMap<>();
    // Lookups from inside update(), including listener callbacks, must see the map being rewritten.
    private volatile Thread updatingThread;
    private final Int2ObjectMap<Region> regionsById = new Int2ObjectOpenHashMap<>();

    private final LongSet pendingAdd = new LongOpenHashSet();
    private final LongSet pendingRemove = new LongOpenHashSet();

    // Ticking chunks per section. A section stays in a region while at least one of its chunks is
    // ticking, so chunk churn inside a section costs nothing.
    private final Long2ObjectMap<LongSet> chunksBySection = new Long2ObjectOpenHashMap<>();

    // See RegionLink. Null while no change is queued.
    private List<RegionLink> links = List.of();
    private List<RegionLink> pendingLinks;
    // The regions near any of the links, as of the last update.
    private Set<Region> linked = Set.of();
    // The links in groups that are near each other, even if nothing ticks between them.
    private List<List<RegionLink>> linkGroups = List.of();
    // During an update: which groups each section is near, by their position in linkGroups. Built
    // when first needed. A section that was removed since does no harm, one that was added does.
    private Long2ObjectMap<IntList> groupsBySection;
    // During an update that changes the links: the regions that they may have held together.
    private Set<Region> unlinked = Set.of();

    private int nextRegionId = 1;
    private long mergeCount;
    private long splitCount;

    public Regionizer(int sectionShift, int mergeRadius, RegionizerListener listener) {
        if (sectionShift < 0 || sectionShift > 8) {
            throw new IllegalArgumentException("sectionShift out of range: " + sectionShift);
        }
        if (mergeRadius < 1) {
            throw new IllegalArgumentException("mergeRadius must be >= 1: " + mergeRadius);
        }
        this.sectionShift = sectionShift;
        this.mergeRadius = mergeRadius;
        this.listener = listener;
    }

    public int sectionShift() {
        return this.sectionShift;
    }

    public int mergeRadius() {
        return this.mergeRadius;
    }

    public int regionCount() {
        return this.regionsById.size();
    }

    public Collection<Region> regions() {
        return Collections.unmodifiableCollection(this.regionsById.values());
    }

    // Of all regions together.
    public int sectionCount() {
        return sectionsForReader().size();
    }

    public long mergeCount() {
        return this.mergeCount;
    }

    public long splitCount() {
        return this.splitCount;
    }

    public Region regionForId(int id) {
        return this.regionsById.get(id);
    }

    public Region regionForSection(long section) {
        return sectionsForReader().get(section);
    }

    public Region regionForChunk(int chunkX, int chunkZ) {
        return sectionsForReader().get(RegionSectionPos.fromChunk(chunkX, chunkZ, this.sectionShift));
    }

    public Region regionForChunkLong(long chunkPos) {
        return sectionsForReader().get(RegionSectionPos.fromChunkLong(chunkPos, this.sectionShift));
    }

    private Long2ObjectMap<Region> sectionsForReader() {
        return Thread.currentThread() == this.updatingThread
            ? this.sectionToRegion
            : this.publishedSections;
    }

    // Chunk key uses the ChunkPos#asLong convention: x low 32 bits, z high 32 bits.
    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkZ << 32) | (chunkX & 0xFFFFFFFFL);
    }

    public void queueAddChunk(int chunkX, int chunkZ) {
        queueAddChunkLong(chunkKey(chunkX, chunkZ));
    }

    // Returns true when the chunk changed which sections are ticking, i.e. a topology change was
    // queued. A chunk joining a section that already ticks changes nothing.
    public boolean queueAddChunkLong(long chunkPos) {
        long section = RegionSectionPos.fromChunkLong(chunkPos, this.sectionShift);
        LongSet chunks = this.chunksBySection.get(section);
        if (chunks == null) {
            chunks = new LongOpenHashSet();
            this.chunksBySection.put(section, chunks);
        }
        if (chunks.add(chunkPos) && chunks.size() == 1) {
            this.pendingAdd.add(section);
            this.pendingRemove.remove(section);
            return true;
        }
        return false;
    }

    public void queueRemoveChunk(int chunkX, int chunkZ) {
        queueRemoveChunkLong(chunkKey(chunkX, chunkZ));
    }

    // Returns true when the chunk was the section's last ticking chunk, so its removal was queued.
    public boolean queueRemoveChunkLong(long chunkPos) {
        long section = RegionSectionPos.fromChunkLong(chunkPos, this.sectionShift);
        LongSet chunks = this.chunksBySection.get(section);
        if (chunks == null) {
            return false;
        }
        if (chunks.remove(chunkPos) && chunks.isEmpty()) {
            this.chunksBySection.remove(section);
            this.pendingRemove.add(section);
            this.pendingAdd.remove(section);
            return true;
        }
        return false;
    }

    public boolean hasPendingChanges() {
        return !this.pendingAdd.isEmpty() || !this.pendingRemove.isEmpty()
            || this.pendingLinks != null;
    }

    // Replaces all links. In the same order as before, or it counts as a change.
    public void queueLinks(List<RegionLink> next) {
        this.pendingLinks = next.equals(this.links) ? null : List.copyOf(next);
    }

    public List<RegionLink> links() {
        return this.links;
    }

    // The regions near a link.
    public Set<Region> linkedRegions() {
        return this.linked;
    }

    // Those that the next update may merge or split because of the links. All have to be idle for it.
    public Set<Region> regionsToRelink() {
        if (this.pendingLinks == null) {
            return this.linked;
        }
        Set<Region> regions = new LinkedHashSet<>(this.linked);
        for (RegionLink link : this.pendingLinks) {
            regions.addAll(regionsNear(link));
        }
        return regions;
    }

    private Set<Region> regionsNear(RegionLink link) {
        Set<Region> near = new LinkedHashSet<>();
        for (LongIterator it = sectionsNear(List.of(link)).iterator(); it.hasNext(); ) {
            near.add(regionForSection(it.nextLong()));
        }
        return near;
    }

    private LongSet sectionsNear(List<RegionLink> links) {
        LongSet near = new LongOpenHashSet();
        for (RegionLink link : links) {
            addSectionsNear(link.home(), near);
            addSectionsNear(link.away(), near);
        }
        return near;
    }

    private void addSectionsNear(RegionLink.Cells cells, LongSet near) {
        Long2ObjectMap<Region> sections = sectionsForReader();
        long minX = (long) cells.minX() - this.mergeRadius;
        long maxX = (long) cells.maxX() + this.mergeRadius;
        long minZ = (long) cells.minZ() - this.mergeRadius;
        long maxZ = (long) cells.maxZ() + this.mergeRadius;
        // Something huge, or flung across the world.
        if ((maxX - minX + 1.0) * (maxZ - minZ + 1.0) > sections.size()) {
            for (LongIterator it = sections.keySet().iterator(); it.hasNext(); ) {
                long section = it.nextLong();
                if (RegionSectionPos.isWithin(section, minX, maxX, minZ, maxZ)) {
                    near.add(section);
                }
            }
            return;
        }
        for (long x = minX; x <= maxX; x++) {
            for (long z = minZ; z <= maxZ; z++) {
                long section = RegionSectionPos.pack((int) x, (int) z);
                if (sections.containsKey(section)) {
                    near.add(section);
                }
            }
        }
    }

    // Main thread, once the affected merge neighborhood and regionsToRelink() are idle.
    public void update() {
        this.updatingThread = Thread.currentThread();
        try {
            if (this.pendingLinks != null) {
                this.links = this.pendingLinks;
                this.linkGroups = groupsOf(this.links);
                this.pendingLinks = null;
                this.unlinked = new LinkedHashSet<>(this.linked);
            }
            if (!this.pendingRemove.isEmpty()) {
                LongSet removals = new LongOpenHashSet(this.pendingRemove);
                this.pendingRemove.clear();
                for (LongIterator it = removals.iterator(); it.hasNext(); ) {
                    applyRemove(it.nextLong());
                }
            }
            if (!this.pendingAdd.isEmpty()) {
                LongSet additions = new LongOpenHashSet(this.pendingAdd);
                this.pendingAdd.clear();
                for (LongIterator it = additions.iterator(); it.hasNext(); ) {
                    applyAdd(it.nextLong());
                }
                this.groupsBySection = null;
            }
            for (Region region : this.unlinked) {
                if (this.regionsById.get(region.id()) == region) {
                    splitIfDisconnected(region);
                }
            }
            this.unlinked = Set.of();
            mergeLinkedRegions();
        } finally {
            this.groupsBySection = null;
            // Topology changes are rare, so copying the whole map here is cheap next to a hash
            // lookup on every worker-side owner query.
            this.publishedSections = new Long2ObjectOpenHashMap<>(this.sectionToRegion);
            this.updatingThread = null;
        }
    }

    private void mergeLinkedRegions() {
        for (Region region : this.linked) {
            region.linkTo(Set.of());
        }
        if (this.links.isEmpty()) {
            this.linked = Set.of();
            return;
        }
        // By a section near each group, since a later group can merge the region of an earlier one.
        Long2ObjectMap<List<RegionLink>> groups = new Long2ObjectOpenHashMap<>();
        for (List<RegionLink> group : this.linkGroups) {
            LongSet near = sectionsNear(group);
            if (near.isEmpty()) {
                continue;
            }
            Set<Region> regions = new LinkedHashSet<>();
            near.forEach((long section) -> regions.add(regionForSection(section)));
            if (regions.size() > 1) {
                List<Region> together = new ArrayList<>(regions);
                merge(largest(together), together);
            }
            groups.computeIfAbsent(near.iterator().nextLong(), key -> new ArrayList<>())
                .addAll(group);
        }
        Map<Region, Set<Object>> owners = new LinkedHashMap<>();
        groups.long2ObjectEntrySet().forEach(entry -> {
            Set<Object> linkedTo = owners.computeIfAbsent(regionForSection(entry.getLongKey()),
                region -> Collections.newSetFromMap(new IdentityHashMap<>()));
            entry.getValue().forEach(link -> linkedTo.add(link.owner()));
        });
        owners.forEach(Region::linkTo);
        this.linked = owners.keySet();
    }

    private List<List<RegionLink>> groupsOf(List<RegionLink> all) {
        List<List<RegionLink>> groups = new ArrayList<>();
        List<RegionLink> rest = new ArrayList<>(all);
        while (!rest.isEmpty()) {
            List<RegionLink> group = new ArrayList<>();
            group.add(rest.removeLast());
            for (int i = 0; i < group.size(); i++) {
                RegionLink link = group.get(i);
                rest.removeIf(other -> link.within(this.mergeRadius, other) && group.add(other));
            }
            groups.add(group);
        }
        return groups;
    }

    private void applyAdd(long section) {
        if (this.sectionToRegion.containsKey(section)) {
            return;
        }

        List<Region> neighbors = neighboringRegions(section);

        if (neighbors.isEmpty()) {
            Region region = new Region(this.nextRegionId++, this.sectionShift);
            region.addSection(section);
            this.regionsById.put(region.id(), region);
            this.sectionToRegion.put(section, region);
            this.listener.onRegionCreated(region);
            return;
        }

        Region survivor = largest(neighbors);
        survivor.addSection(section);
        this.sectionToRegion.put(section, survivor);

        if (neighbors.size() > 1) {
            merge(survivor, neighbors);
        }
    }

    private void merge(Region survivor, List<Region> regions) {
        List<Region> absorbed = new ArrayList<>(regions.size() - 1);
        for (Region other : regions) {
            if (other == survivor) {
                continue;
            }
            for (LongIterator it = other.sections().iterator(); it.hasNext(); ) {
                long s = it.nextLong();
                survivor.addSection(s);
                this.sectionToRegion.put(s, survivor);
            }
            this.regionsById.remove(other.id());
            absorbed.add(other);
            if (this.unlinked.contains(other)) {
                this.unlinked.add(survivor);
            }
        }
        this.mergeCount++;
        this.listener.onRegionsMerged(survivor, absorbed);
        for (Region dead : absorbed) {
            this.listener.onRegionDestroyed(dead);
        }
    }

    private void applyRemove(long section) {
        Region region = this.sectionToRegion.remove(section);
        if (region == null) {
            return;
        }
        region.removeSection(section);

        if (region.sectionCount() == 0) {
            this.regionsById.remove(region.id());
            this.listener.onRegionDestroyed(region);
            return;
        }

        splitIfDisconnected(region);
    }

    private void splitIfDisconnected(Region region) {
        List<LongSet> components = connectedComponents(region.sections());
        if (components.size() > 1) {
            components = joinLinked(components);
        }
        if (components.size() <= 1) {
            return;
        }
        splitRegion(region, components);
    }

    private void splitRegion(Region region, List<LongSet> components) {
        // The largest component keeps the original region so that region identity is as stable as
        // possible; the rest become new regions.
        int largestIndex = largestComponent(components);

        List<Region> splitOff = new ArrayList<>(components.size() - 1);
        for (int i = 0; i < components.size(); i++) {
            if (i == largestIndex) {
                continue;
            }
            splitOff.add(splitComponent(region, components.get(i)));
        }

        this.splitCount++;
        this.listener.onRegionSplit(region, splitOff);
        for (Region fresh : splitOff) {
            this.listener.onRegionCreated(fresh);
        }
    }

    private static int largestComponent(List<LongSet> components) {
        int largest = 0;
        for (int i = 1; i < components.size(); i++) {
            if (components.get(i).size() > components.get(largest).size()) {
                largest = i;
            }
        }
        return largest;
    }

    private Region splitComponent(Region original, LongSet component) {
        Region fresh = new Region(this.nextRegionId++, this.sectionShift);
        fresh.addAllSections(component);
        this.regionsById.put(fresh.id(), fresh);
        for (LongIterator it = component.iterator(); it.hasNext(); ) {
            long section = it.nextLong();
            original.removeSection(section);
            this.sectionToRegion.put(section, fresh);
        }
        return fresh;
    }

    private List<Region> neighboringRegions(long section) {
        int sx = RegionSectionPos.x(section);
        int sz = RegionSectionPos.z(section);
        List<Region> found = new ArrayList<>(4);
        for (int dx = -this.mergeRadius; dx <= this.mergeRadius; dx++) {
            for (int dz = -this.mergeRadius; dz <= this.mergeRadius; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                Region region = this.sectionToRegion.get(RegionSectionPos.pack(sx + dx, sz + dz));
                if (region != null && !found.contains(region)) {
                    found.add(region);
                }
            }
        }
        return found;
    }

    private static Region largest(List<Region> regions) {
        Region best = regions.get(0);
        for (int i = 1; i < regions.size(); i++) {
            if (regions.get(i).sectionCount() > best.sectionCount()) {
                best = regions.get(i);
            }
        }
        return best;
    }

    private List<LongSet> connectedComponents(LongSet sections) {
        List<LongSet> components = new ArrayList<>();
        LongSet unvisited = new LongOpenHashSet(sections);

        while (!unvisited.isEmpty()) {
            long start = unvisited.iterator().nextLong();
            unvisited.remove(start);
            components.add(connectedComponent(start, unvisited));
        }
        return components;
    }

    // Joins the components that are near the same group of links.
    private List<LongSet> joinLinked(List<LongSet> components) {
        if (this.linkGroups.isEmpty()) {
            return components;
        }
        Int2ObjectMap<LongSet> byGroup = new Int2ObjectOpenHashMap<>();
        List<LongSet> joined = new ArrayList<>(components.size());
        for (LongSet component : components) {
            IntSet groups = groupsNear(component);
            Set<LongSet> others = componentsNear(groups, byGroup);
            LongSet together = union(component, others);
            if (!others.isEmpty()) {
                joined.removeIf(others::contains);
                byGroup.replaceAll((group, near) -> others.contains(near) ? together : near);
            }
            for (IntIterator it = groups.iterator(); it.hasNext(); ) {
                byGroup.put(it.nextInt(), together);
            }
            joined.add(together);
        }
        return joined;
    }

    private IntSet groupsNear(LongSet component) {
        IntSet groups = new IntOpenHashSet();
        for (LongIterator it = component.iterator(); it.hasNext(); ) {
            groups.addAll(groupsNear(it.nextLong()));
        }
        return groups;
    }

    private static Set<LongSet> componentsNear(IntSet groups, Int2ObjectMap<LongSet> byGroup) {
        Set<LongSet> components = Collections.newSetFromMap(new IdentityHashMap<>());
        for (IntIterator it = groups.iterator(); it.hasNext(); ) {
            LongSet component = byGroup.get(it.nextInt());
            if (component != null) {
                components.add(component);
            }
        }
        return components;
    }

    private static LongSet union(LongSet component, Set<LongSet> others) {
        LongSet together = component;
        for (LongSet other : others) {
            LongSet larger = other.size() > together.size() ? other : together;
            larger.addAll(larger == other ? together : other);
            together = larger;
        }
        return together;
    }

    private IntList groupsNear(long section) {
        if (this.groupsBySection == null) {
            this.groupsBySection = new Long2ObjectOpenHashMap<>();
            for (int i = 0; i < this.linkGroups.size(); i++) {
                int group = i;
                sectionsNear(this.linkGroups.get(i)).forEach((long near) ->
                    this.groupsBySection.computeIfAbsent(near, key -> new IntArrayList(1))
                        .add(group));
            }
        }
        return this.groupsBySection.getOrDefault(section, IntLists.EMPTY_LIST);
    }

    private LongSet connectedComponent(long start, LongSet unvisited) {
        LongSet component = new LongOpenHashSet();
        component.add(start);
        LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
        queue.enqueue(start);

        while (!queue.isEmpty()) {
            addConnectedNeighbors(queue.dequeueLong(), unvisited, component, queue);
        }
        return component;
    }

    private void addConnectedNeighbors(long current, LongSet unvisited, LongSet component,
                                       LongArrayFIFOQueue queue) {
        int cx = RegionSectionPos.x(current);
        int cz = RegionSectionPos.z(current);
        for (int dx = -this.mergeRadius; dx <= this.mergeRadius; dx++) {
            for (int dz = -this.mergeRadius; dz <= this.mergeRadius; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                long neighbor = RegionSectionPos.pack(cx + dx, cz + dz);
                if (unvisited.remove(neighbor)) {
                    component.add(neighbor);
                    queue.enqueue(neighbor);
                }
            }
        }
    }
}
