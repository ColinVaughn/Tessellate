package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.objects.ReferenceLinkedOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

// Per-region replacement for vanilla's EntityTickList, whose forEach cannot be iterated
// concurrently. Kept out of Region so the regionizer core stays free of Minecraft types and
// unit-testable. The linked map keeps vanilla's entity tick order within a region.
public final class RegionTickState {

    private final int regionId;
    private final Int2ObjectLinkedOpenHashMap<Entity> entities = new Int2ObjectLinkedOpenHashMap<>();

    private final List<Entity> snapshot = new ArrayList<>();

    private final List<TickingBlockEntity> blockEntityBuffer = new ArrayList<>();
    private volatile int reportedBlockEntityCount;

    public RegionTickState(int regionId) {
        this.regionId = regionId;
    }

    public int regionId() {
        return this.regionId;
    }

    public int entityCount() {
        return this.entities.size();
    }

    public boolean addEntity(Entity entity) {
        return this.entities.put(entity.getId(), entity) == null;
    }

    public boolean removeEntity(Entity entity) {
        return this.entities.remove(entity.getId()) != null;
    }

    public boolean containsEntity(Entity entity) {
        return this.entities.containsKey(entity.getId());
    }

    public boolean ownsWhileInFlight(Entity entity) {
        return this.isInFlight() && this.containsEntity(entity);
    }

    public Iterable<Int2ObjectMap.Entry<Entity>> entries() {
        return this.entities.int2ObjectEntrySet();
    }

    // The entity itself, not another one that took over its id.
    boolean holds(Entity entity) {
        return this.entities.get(entity.getId()) == entity;
    }

    public void absorb(RegionTickState other) {
        for (Int2ObjectMap.Entry<Entity> entry : other.entities.int2ObjectEntrySet()) {
            this.entities.put(entry.getIntKey(), entry.getValue());
        }
        other.entities.clear();
        RegionPass theirs = other.takeCarried();
        if (theirs != null) {
            RegionPass part = theirs.split(entity -> true, ticker -> true);
            theirs.end();
            RegionPass ours = takeCarried();
            if (ours != null) {
                carry(ours);
            }
            carry(part);
        }
    }

    // The entities a pass has to tick, and the players among all entities of the region.
    record Members(List<Entity> due, Set<Entity> players) {
        static final Members NONE = new Members(List.of(), Set.of());
    }

    Members members(LevelRegionIndex.RegionRun run) {
        List<Entity> due = new ArrayList<>((int) (this.entities.size() * run.share()) + 1);
        Set<Entity> players = Set.of();
        for (Entity entity : this.entities.values()) {
            if (run.includes(entity.getId())) {
                due.add(entity);
            }
            if (RegionTurn.isPlayer(entity)) {
                if (players.isEmpty()) {
                    players = new ReferenceLinkedOpenHashSet<>();
                }
                players.add(entity);
            }
        }
        return new Members(due, players);
    }

    // Returns a reused buffer; valid until the next snapshot() or clearSnapshot().
    public List<Entity> snapshot() {
        this.snapshot.clear();
        if (!this.entities.isEmpty()) {
            this.snapshot.addAll(this.entities.values());
        }
        return this.snapshot;
    }

    public List<Entity> currentSnapshot() {
        return this.snapshot;
    }

    public void clearSnapshot() {
        this.snapshot.clear();
    }

    // In async mode a region still in flight at the next server tick is skipped, so a slow region
    // ticks less often without stalling its neighbors. The main thread must also never touch the
    // entity map or snapshot of an in-flight region.
    private final RegionGate gate = new RegionGate();
    // The region's latest turn. Only touched by the main thread while the region is idle, and by
    // the worker running it.
    @Nullable private RegionTurn turn;
    // Handed over by a region this one was merged with or split from.
    @Nullable private RegionPass carried;
    // The latest slice of the region that a pass has begun with.
    private long begunSlice = -1L;

    RegionGate gate() {
        return this.gate;
    }

    public boolean isInFlight() {
        return this.gate.isInFlight();
    }

    public long gateTick() {
        return this.gate.lastRunTick();
    }

    public boolean tryClaim() {
        return this.gate.tryClaim();
    }

    public void release() {
        this.gate.release();
    }

    // Main thread: waits until the region has finished its turn or, once that takes too long, has
    // stopped in the middle of it. See RegionGate.
    public void awaitIdle() {
        this.gate.awaitIdle();
    }

    RegionTurn turn() {
        return this.turn;
    }

    void beginTurn(RegionTurn next) {
        this.turn = next;
    }

    // Main thread. False while a running region leaves it open. A slice that gets no pass would have
    // to wait until all others had one.
    boolean hasBegunSlice(long slice) {
        if (!isInFlight()) {
            noteBegunSlice();
        }
        return this.begunSlice == slice;
    }

    private void noteBegunSlice() {
        if (this.turn != null) {
            this.begunSlice = Math.max(this.begunSlice, this.turn.begunSlice());
        }
    }

    // Whether the region got to the new pass of its latest turn. Only while it is idle.
    boolean startedNewPass() {
        return this.turn == null || this.turn.startedNewPass();
    }

    // Whether the region stopped in the middle of a pass. Only while it is idle.
    public boolean isUnfinished() {
        return this.carried != null || this.turn != null && this.turn.isUnfinished();
    }

    void carry(RegionPass pass) {
        if (this.carried == null) {
            this.carried = pass;
        } else {
            this.carried.append(pass);
        }
    }

    // Ends the latest turn and returns what it left unfinished.
    @Nullable
    RegionPass takeCarried() {
        if (this.turn != null) {
            this.turn.broadcastIfNotQueued();
            noteBegunSlice();
            RegionPass left = this.turn.takeCarried();
            this.turn = null;
            if (left != null) {
                carry(left);
            }
        }
        RegionPass all = this.carried;
        this.carried = null;
        return all;
    }

    // For when something else ticks everything in the region, such as barrier mode.
    void dropTurn() {
        RegionPass left = takeCarried();
        if (left != null) {
            left.end();
        }
    }

    public void clearBlockEntityBuffer() {
        this.blockEntityBuffer.clear();
        this.reportedBlockEntityCount = 0;
    }

    public void bufferBlockEntity(TickingBlockEntity ticker) {
        this.blockEntityBuffer.add(ticker);
        this.reportedBlockEntityCount = this.blockEntityBuffer.size();
    }

    public List<TickingBlockEntity> blockEntityBuffer() {
        return this.blockEntityBuffer;
    }

    private final List<TickingBlockEntity> blockEntitySlice = new ArrayList<>();

    // Keyed on position rather than list order, so a block entity stays in the same slice as the
    // list is rebuilt each tick. Those in everySlice tick in all of them.
    public List<TickingBlockEntity> sliceBlockEntities(Region region, int slice,
                                                       Predicate<TickingBlockEntity> everySlice) {
        this.blockEntitySlice.clear();
        for (TickingBlockEntity ticker : this.blockEntityBuffer) {
            BlockPos pos = ticker.getPos();
            int key = pos == null ? 0 : pos.hashCode();
            if (region.memberInSlice(key, slice) || everySlice.test(ticker)) {
                this.blockEntitySlice.add(ticker);
            }
        }
        return this.blockEntitySlice;
    }

    public int blockEntityCount() {
        return this.reportedBlockEntityCount;
    }

    public void reportBlockEntityCount(int count) {
        this.reportedBlockEntityCount = count;
    }

}
