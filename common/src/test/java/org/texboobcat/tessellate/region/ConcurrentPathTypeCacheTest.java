package org.texboobcat.tessellate.region;

import net.minecraft.core.BlockPos;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.pathfinder.PathType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import it.unimi.dsi.fastutil.HashCommon;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ConcurrentPathTypeCacheTest {

    private static final PathType[] TYPES = PathType.values();

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private final Map<BlockPos, PathType> blocks = new ConcurrentHashMap<>();
    private final AtomicInteger computed = new AtomicInteger();
    private Runnable whileComputing = () -> { };
    private final ConcurrentPathTypeCache cache = new ConcurrentPathTypeCache() {
        @Override
        PathType compute(BlockGetter level, BlockPos pos) {
            computed.incrementAndGet();
            PathType type = blocks.getOrDefault(pos, PathType.OPEN);
            whileComputing.run();
            return type;
        }
    };

    private PathType read(BlockPos pos) {
        return this.cache.getOrCompute(EmptyBlockGetter.INSTANCE, pos);
    }

    private void change(BlockPos pos, PathType type) {
        this.blocks.put(pos, type);
        this.cache.invalidate(pos);
    }

    // Four times as many as slots, so many collide.
    private static List<BlockPos> positions(Random random) {
        List<BlockPos> positions = new ArrayList<>();
        int[] limits = {8, 300, 30_000_000};
        for (int i = 0; i < 1 << 18; i++) {
            int limit = limits[i % limits.length];
            positions.add(new BlockPos(random.nextInt(-limit, limit), random.nextInt(-64, 320),
                random.nextInt(-limit, limit)));
        }
        return positions;
    }

    @Test
    void everyPositionKeepsItsOwnType() {
        Random random = new Random(3);
        List<BlockPos> positions = positions(random);
        for (BlockPos pos : positions) {
            this.blocks.put(pos, TYPES[random.nextInt(TYPES.length)]);
        }
        for (int i = 0; i < 2_000_000; i++) {
            BlockPos pos = positions.get(random.nextInt(random.nextBoolean() ? 100
                : positions.size()));
            if (random.nextInt(20) == 0) {
                change(pos, TYPES[random.nextInt(TYPES.length)]);
            }
            assertEquals(this.blocks.get(pos), read(pos));
        }
    }

    @Test
    void aTypeIsComputedOnceUntilItsBlockChanges() {
        BlockPos pos = new BlockPos(-5, 70, 9);
        read(pos);
        read(pos);
        assertEquals(1, this.computed.get());
        change(pos, PathType.LAVA);
        assertEquals(PathType.LAVA, read(pos));
        read(pos);
        assertEquals(2, this.computed.get());
    }

    @Test
    void aBlockThatChangesMeanwhileIsReadAgain() {
        BlockPos pos = new BlockPos(1, 2, 3);
        this.whileComputing = () -> change(pos, PathType.WATER);
        assertEquals(PathType.OPEN, read(pos));
        this.whileComputing = () -> { };
        assertEquals(PathType.WATER, read(pos));
    }

    @Test
    void aChangeCountsWhileAnotherPositionHasTheSlot() {
        BlockPos first = new BlockPos(1, 2, 3);
        BlockPos second = sharesSlotWith(first);
        read(first);
        this.whileComputing = () -> {
            this.whileComputing = () -> { };
            change(second, PathType.WATER);
            read(first);
        };
        assertEquals(PathType.OPEN, read(second));
        assertEquals(PathType.WATER, read(second));
    }

    private static BlockPos sharesSlotWith(BlockPos pos) {
        long slot = HashCommon.mix(pos.asLong()) & 0xFFFF;
        for (int x = 100; ; x++) {
            BlockPos other = new BlockPos(x, 64, 0);
            if ((HashCommon.mix(other.asLong()) & 0xFFFF) == slot) {
                return other;
            }
        }
    }

    @Test
    void everyTypeIsKept() {
        for (PathType type : TYPES) {
            BlockPos pos = new BlockPos(type.ordinal(), 64, 0);
            change(pos, type);
            read(pos);
            int before = this.computed.get();
            assertEquals(type, read(pos));
            assertEquals(before, this.computed.get(), type.toString());
        }
    }

    @Test
    void aChunkThatIsNotLoadedIsReadAgain() {
        BlockPos pos = new BlockPos(4, 64, 4);
        BlockGetter unloaded = new BlockGetter() {
            @Override
            public BlockEntity getBlockEntity(BlockPos at) {
                return null;
            }

            @Override
            public BlockState getBlockState(BlockPos at) {
                return Blocks.VOID_AIR.defaultBlockState();
            }

            @Override
            public FluidState getFluidState(BlockPos at) {
                return getBlockState(at).getFluidState();
            }

            @Override
            public int getHeight() {
                return 384;
            }

            @Override
            public int getMinBuildHeight() {
                return -64;
            }
        };
        assertEquals(PathType.OPEN, this.cache.getOrCompute(unloaded, pos));
        this.blocks.put(pos, PathType.BLOCKED);
        assertEquals(PathType.BLOCKED, read(pos));
    }

    @Test
    void regionsReadWhileBlocksChange() throws Exception {
        List<BlockPos> positions = positions(new Random(4)).subList(0, 60_000);
        AtomicBoolean done = new AtomicBoolean();
        List<Thread> readers = new ArrayList<>();
        for (int t = 0; t < 4; t++) {
            Random random = new Random(t);
            Thread reader = new Thread(() -> {
                while (!done.get()) {
                    read(positions.get(random.nextInt(positions.size())));
                }
            });
            reader.start();
            readers.add(reader);
        }
        Random random = new Random(9);
        for (int i = 0; i < 1_000_000; i++) {
            change(positions.get(random.nextInt(positions.size())),
                TYPES[random.nextInt(TYPES.length)]);
        }
        done.set(true);
        for (Thread reader : readers) {
            reader.join();
        }
        for (BlockPos pos : positions) {
            assertEquals(this.blocks.getOrDefault(pos, PathType.OPEN), read(pos));
        }
    }
}
