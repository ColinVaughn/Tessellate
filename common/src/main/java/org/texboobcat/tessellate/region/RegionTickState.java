package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;

import java.util.ArrayList;
import java.util.List;

// Per-region replacement for vanilla's EntityTickList, whose forEach cannot be iterated
// concurrently. Kept out of Region so the regionizer core stays free of Minecraft types and
// unit-testable. The linked map keeps vanilla's entity tick order within a region.
public final class RegionTickState {

    private final int regionId;
    private final Int2ObjectLinkedOpenHashMap<Entity> entities = new Int2ObjectLinkedOpenHashMap<>();

    private final List<Entity> snapshot = new ArrayList<>();

    // Rebuilt every tick from the level's list (see LevelRegionIndex.prepareBlockEntityTickers).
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

    public void absorb(RegionTickState other) {
        for (Int2ObjectMap.Entry<Entity> entry : other.entities.int2ObjectEntrySet()) {
            this.entities.put(entry.getIntKey(), entry.getValue());
        }
        other.entities.clear();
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
    private final java.util.concurrent.atomic.AtomicBoolean inFlight =
        new java.util.concurrent.atomic.AtomicBoolean();

    public boolean isInFlight() {
        return this.inFlight.get();
    }

    public boolean tryClaim() {
        return this.inFlight.compareAndSet(false, true);
    }

    public void release() {
        this.inFlight.set(false);
    }

    // Spins before parking: the region is usually idle or microseconds from finishing, and parking
    // would cost more than the wait.
    public void awaitIdle() {
        if (!this.inFlight.get()) {
            return;
        }
        for (int spin = 0; spin < 256; spin++) {
            if (!this.inFlight.get()) {
                return;
            }
            Thread.onSpinWait();
        }
        RegionWorkers.blockForRegions(() -> {
            while (this.inFlight.get()) {
                java.util.concurrent.locks.LockSupport.parkNanos(50_000L);
            }
        });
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
    // list is rebuilt each tick.
    public List<TickingBlockEntity> sliceBlockEntities(Region region, int slice) {
        this.blockEntitySlice.clear();
        for (TickingBlockEntity ticker : this.blockEntityBuffer) {
            BlockPos pos = ticker.getPos();
            int key = pos == null ? 0 : pos.hashCode();
            if (region.memberInSlice(key, slice)) {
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
