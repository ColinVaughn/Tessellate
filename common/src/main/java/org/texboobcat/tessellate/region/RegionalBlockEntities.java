package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import it.unimi.dsi.fastutil.objects.ReferenceSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

// Main thread only.
public final class RegionalBlockEntities {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String PISTON_TICKER = "minecraft:piston";

    private final String levelKey;
    private final Regionizer regionizer;
    // Shared with LevelRegionIndex.
    private final Int2ObjectMap<RegionTickState> states;
    private final RegionTickState orphans;

    private long lastGroupNanos;
    private int orphanCount;
    private final Set<String> unplaceableTickerTypes = new HashSet<>();
    private final Reference2ObjectMap<TickingBlockEntity, BlockPos> tickerPositions =
        new Reference2ObjectOpenHashMap<>();
    private final ReferenceSet<TickingBlockEntity> pistonTickers = new ReferenceOpenHashSet<>();

    RegionalBlockEntities(String levelKey, Regionizer regionizer,
                          Int2ObjectMap<RegionTickState> states, RegionTickState orphans) {
        this.levelKey = levelKey;
        this.regionizer = regionizer;
        this.states = states;
        this.orphans = orphans;
    }

    private void prepare(List<TickingBlockEntity> tickers) {
        long start = System.nanoTime();

        Iterator<TickingBlockEntity> compacting = tickers.iterator();
        while (compacting.hasNext()) {
            TickingBlockEntity ticker = compacting.next();
            if (ticker.isRemoved()) {
                forget(ticker);
                compacting.remove();
            }
        }

        for (RegionTickState state : this.states.values()) {
            state.clearBlockEntityBuffer();
        }
        this.orphans.clearBlockEntityBuffer();

        for (TickingBlockEntity ticker : tickers) {
            BlockPos pos = positionOf(ticker);
            if (pos == null) {
                reportUnplaceable(ticker);
                this.orphans.bufferBlockEntity(ticker);
                continue;
            }
            stateForPos(pos).bufferBlockEntity(ticker);
        }

        this.lastGroupNanos = System.nanoTime() - start;
        this.orphanCount = this.orphans.blockEntityCount();
    }

    // Copies, because an async task may still be reading when the next tick reuses the buffers.
    public Int2ObjectMap<List<TickingBlockEntity>> snapshot(List<TickingBlockEntity> tickers) {
        long start = System.nanoTime();
        dropRemoved(tickers);

        Int2ObjectOpenHashMap<List<TickingBlockEntity>> grouped = new Int2ObjectOpenHashMap<>();
        int unowned = group(tickers, grouped);
        // After grouping, which sizes the new lists from these counts.
        for (RegionTickState state : this.states.values()) {
            state.reportBlockEntityCount(0);
        }
        reportCounts(grouped);
        this.lastGroupNanos = System.nanoTime() - start;
        this.orphanCount = unowned;
        return grouped;
    }

    public void add(List<TickingBlockEntity> tickers,
                    Int2ObjectMap<List<TickingBlockEntity>> grouped) {
        Int2ObjectMap<List<TickingBlockEntity>> added = new Int2ObjectOpenHashMap<>();
        this.orphanCount += group(tickers, added);
        added.forEach((id, more) -> grouped.merge(id, more, (before, after) -> {
            List<TickingBlockEntity> all = new ArrayList<>(before.size() + after.size());
            all.addAll(before);
            all.addAll(after);
            return all;
        }));
        reportCounts(grouped);
    }

    public void dropRemoved(List<TickingBlockEntity> tickers) {
        tickers.removeIf(ticker -> {
            if (!ticker.isRemoved()) {
                return false;
            }
            forget(ticker);
            return true;
        });
    }

    private void forget(TickingBlockEntity ticker) {
        this.tickerPositions.remove(ticker);
        this.pistonTickers.remove(ticker);
    }

    private int group(List<TickingBlockEntity> tickers,
                      Int2ObjectMap<List<TickingBlockEntity>> grouped) {
        int unowned = 0;
        long lastChunk = Long.MIN_VALUE;
        Region region = null;
        for (TickingBlockEntity ticker : tickers) {
            BlockPos pos = positionOf(ticker);
            if (pos == null) {
                reportUnplaceable(ticker);
                groupOf(grouped, -1).add(ticker);
                unowned++;
                continue;
            }
            if (ChunkPos.asLong(pos) != lastChunk) {
                lastChunk = ChunkPos.asLong(pos);
                region = this.regionizer.regionForChunk(
                    SectionPos.blockToSectionCoord(pos.getX()),
                    SectionPos.blockToSectionCoord(pos.getZ()));
            }
            if (region == null) {
                groupOf(grouped, -1).add(ticker);
                unowned++;
            } else {
                groupOf(grouped, region.id()).add(ticker);
            }
        }
        return unowned;
    }

    List<TickingBlockEntity> dueIn(LevelRegionIndex.RegionRun run,
                                   List<TickingBlockEntity> tickers) {
        if (run.slice() < 0) {
            return tickers;
        }
        List<TickingBlockEntity> due =
            new ArrayList<>((int) (tickers.size() * run.share()) + 1);
        for (TickingBlockEntity ticker : tickers) {
            BlockPos pos = positionOf(ticker);
            // Repeaters are never throttled, and pistons that fall behind them drop their blocks.
            if (pos == null || run.includes(pos.hashCode())
                || this.pistonTickers.contains(ticker)) {
                due.add(ticker);
            }
        }
        return due;
    }

    private List<TickingBlockEntity> groupOf(Int2ObjectMap<List<TickingBlockEntity>> grouped,
                                             int regionId) {
        List<TickingBlockEntity> group = grouped.get(regionId);
        if (group != null) {
            return group;
        }
        RegionTickState state = this.states.get(regionId);
        int previousSize = regionId < 0 ? this.orphanCount
            : state == null ? 0 : state.blockEntityCount();
        group = new ArrayList<>(previousSize);
        grouped.put(regionId, group);
        return group;
    }

    private void reportCounts(Map<Integer, List<TickingBlockEntity>> grouped) {
        for (Map.Entry<Integer, List<TickingBlockEntity>> entry : grouped.entrySet()) {
            if (entry.getKey() >= 0) {
                this.states.computeIfAbsent(entry.getKey(), RegionTickState::new)
                    .reportBlockEntityCount(entry.getValue().size());
            }
        }
    }

    public Iterator<TickingBlockEntity> order(List<TickingBlockEntity> tickers) {
        prepare(tickers);

        List<Region> regionOrder = new ArrayList<>(this.states.size() + 1);
        List<List<TickingBlockEntity>> buffers = new ArrayList<>(this.states.size() + 1);
        for (Region region : this.regionizer.regions()) {
            RegionTickState state = this.states.get(region.id());
            if (state == null) {
                continue;
            }
            regionOrder.add(region);
            int slice = region.currentSlice();
            buffers.add(slice < 0 ? state.blockEntityBuffer() : state.sliceBlockEntities(
                region, slice, this.pistonTickers::contains));
        }
        regionOrder.add(null);
        buffers.add(this.orphans.blockEntityBuffer());

        return new RegionOrderedTickers(tickers, regionOrder, buffers, this::forget);
    }

    // Lithium's sleeping block entities rebind to a delegate whose getPos() returns null. Block
    // entities never move, so the position seen while the ticker was awake stays valid.
    @Nullable
    private BlockPos positionOf(TickingBlockEntity ticker) {
        BlockPos pos = ticker.getPos();
        if (pos != null) {
            if (this.tickerPositions.putIfAbsent(ticker, pos) == null
                    && PISTON_TICKER.equals(ticker.getType())) {
                this.pistonTickers.add(ticker);
            }
            return pos;
        }
        return this.tickerPositions.get(ticker);
    }

    private void reportUnplaceable(TickingBlockEntity ticker) {
        String type = ticker.getClass().getName();
        if (this.unplaceableTickerTypes.add(type)) {
            LOGGER.warn("[{}] block entity ticker {} reports a null position "
                    + "(type '{}', removed={}); it cannot be assigned to a region and will be "
                    + "ticked last. Regional attribution for it is unavailable.",
                this.levelKey, type, safeType(ticker), ticker.isRemoved());
        }
    }

    private static String safeType(TickingBlockEntity ticker) {
        try {
            return ticker.getType();
        } catch (RuntimeException e) {
            return "<threw " + e.getClass().getSimpleName() + ">";
        }
    }

    private RegionTickState stateForPos(BlockPos pos) {
        Region region = this.regionizer.regionForChunk(
            SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
        if (region == null) {
            return this.orphans;
        }
        return this.states.computeIfAbsent(region.id(), RegionTickState::new);
    }

    public long lastGroupNanos() {
        return this.lastGroupNanos;
    }

    public int orphanCount() {
        return this.orphanCount;
    }

    // Removed block entities report position 0, 0, 0 in vanilla.
    @Nullable
    Region regionOf(TickingBlockEntity ticker) {
        BlockPos pos = ticker.isRemoved() ? null : positionOf(ticker);
        return pos == null ? null : this.regionizer.regionForChunk(pos.getX() >> 4, pos.getZ() >> 4);
    }
}
