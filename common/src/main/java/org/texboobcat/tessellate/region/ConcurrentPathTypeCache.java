package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.HashCommon;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathTypeCache;
import org.texboobcat.tessellate.mixin.accessor.WalkNodeEvaluatorInvoker;

import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Vanilla's path cache, shared by all regions of a level and with 16 times the slots.
 *
 * <p>Each slot is a single long, so reads and writes are atomic. {@link HashCommon#mix} is a
 * bijection: its lowest 16 bits select the slot, which stores the other 48. The slot's lowest 8
 * bits are the path type plus one, or zero if empty. The 8 between change with every invalidation,
 * so a type computed before a block change is not stored after it.
 */
public class ConcurrentPathTypeCache extends PathTypeCache {

    private static final int SLOTS = 1 << 16;
    private static final long POSITION = -SLOTS;
    private static final long TYPE = 0xFFL;
    private static final long CHANGES = 0xFF00L;
    private static final long ONE_CHANGE = 0x100L;
    private static final PathType[] TYPES = PathType.values();

    private final AtomicLongArray slots = new AtomicLongArray(SLOTS);

    @Override
    public PathType getOrCompute(BlockGetter level, BlockPos pos) {
        long mixed = HashCommon.mix(pos.asLong());
        int slot = slotOf(mixed);
        long seen = this.slots.get(slot);
        int type = (int) (seen & TYPE);
        if (type != 0 && ((seen ^ mixed) & POSITION) == 0L) {
            return TYPES[type - 1];
        }

        PathType computed = compute(level, pos);
        // Mods can add path types that do not fit. An unloaded chunk reads as void air, and nothing
        // invalidates its positions when it loads.
        if (computed.ordinal() < TYPE && (computed != PathType.OPEN
            || !level.getBlockState(pos).is(Blocks.VOID_AIR))) {
            this.slots.compareAndSet(slot, seen,
                mixed & POSITION | seen & CHANGES | computed.ordinal() + 1L);
        }
        return computed;
    }

    // Overridden in tests.
    PathType compute(BlockGetter level, BlockPos pos) {
        return WalkNodeEvaluatorInvoker.tessellate$getPathTypeFromState(level, pos);
    }

    @Override
    public void invalidate(BlockPos pos) {
        this.slots.updateAndGet(slotOf(HashCommon.mix(pos.asLong())),
            seen -> seen + ONE_CHANGE & CHANGES);
    }

    private static int slotOf(long mixed) {
        return (int) mixed & SLOTS - 1;
    }
}
