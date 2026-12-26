package org.texboobcat.tessellate.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.behavior.AcquirePoi;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.behavior.SetClosestHomeAsWalkTarget;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.RedstoneWallTorchBlock;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BellBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.storage.ChunkSerializer;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.minecraft.world.ticks.SavedTick;
import net.minecraft.world.ticks.TickPriority;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.guard.RegionThreadContext;
import org.texboobcat.tessellate.mixin.accessor.ServerLevelEntityManagerAccessor;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.EntityStorageBinding;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.MainThreadTypes;
import org.texboobcat.tessellate.region.MainThreadCalls;
import org.texboobcat.tessellate.region.Region;
import org.texboobcat.tessellate.region.RegionLink;
import org.texboobcat.tessellate.region.RegionLinks;
import org.texboobcat.tessellate.region.RegionShardedEntityStorage;
import org.texboobcat.tessellate.region.RegionTickState;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;
import org.texboobcat.tessellate.region.RegionalBlockEntities;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IntSummaryStatistics;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

// A region whose tick takes far longer than a server tick, while the main thread needs it in every
// tick, as it does for a region with a player in it. The main thread must get it in time, and the
// region must neither lose nor repeat any work.
//
// Run in a batch of their own: they switch throttling off, which would tick a changing part of the
// region at a time, and fill level-wide queues that other tests count.
public final class SlowRegionGameTestCases {

    public static final String BATCH = "slowRegions";
    // For the test that switches the mode of the whole server.
    public static final String MODE_BATCH = "slowRegionModes";
    // For tests with a single worker. Each needs a batch of its own.
    public static final String ONE_WORKER_BATCH = "slowRegionsOneWorker";
    public static final String CLOCK_BATCH = "slowRegionsClock";
    // For regions that have to stop in the middle of their scheduled ticks.
    public static final String DUE_BATCH = "slowRegionsDue";
    public static final String ASK_BATCH = "askMainThread";
    // For the test that needs throttling.
    public static final String THROTTLED_BATCH = "slowRegionsThrottled";

    private static final AtomicInteger RUNNING = new AtomicInteger();
    private static boolean throttlingBefore;
    private static final Map<ChunkPos, Long> LONGEST_WAIT = new HashMap<>();

    private static final int UNIT_MILLIS = 5;
    // 400 ms for one tick of the region.
    private static final int UNITS = 80;
    private static final long LONGEST_WAIT_MILLIS = 300L;
    private static final int SET_BACK = 500;

    private SlowRegionGameTestCases() {
    }

    private interface SlowTest {
        // The sequence goes on once the chunk has a region that ticks.
        void run(LevelRegionIndex index, ChunkPos chunk, GameTestSequence sequence);
    }

    // Every test gets a region of its own, far from the others. Tests that build something also stay
    // away from those in other batches: what is scheduled there is saved with the chunk.
    private static void withOwnRegion(GameTestHelper helper, int chunksAway, SlowTest test) {
        ServerLevel level = helper.getLevel();
        LevelRegionIndex index = RegionTracker.index(level);
        helper.assertTrue(index != null && Config.asyncRegionLoops, "async region loops are off");
        if (RUNNING.getAndIncrement() == 0) {
            throttlingBefore = Config.adaptiveThrottling;
        }
        // A test that failed may have left it on.
        Config.adaptiveThrottling = false;
        ChunkPos start = new ChunkPos(helper.absolutePos(BlockPos.ZERO));
        ChunkPos chunk = new ChunkPos(start.x, start.z + chunksAway);
        forceTicking(level, chunk);
        test.run(index, chunk, helper.startSequence()
            .thenWaitUntil(() -> assertTicking(helper, index, chunk)));
    }

    // The test server does not pause between ticks, so a test could time out before a chunk that
    // loads by itself is there.
    private static void forceTicking(ServerLevel level, ChunkPos chunk) {
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                level.getChunk(chunk.x + x, chunk.z + z);
            }
        }
        level.setChunkForced(chunk.x, chunk.z, true);
    }

    private static void release(ServerLevel level, ChunkPos... chunks) {
        for (ChunkPos chunk : chunks) {
            level.setChunkForced(chunk.x, chunk.z, false);
        }
        if (RUNNING.decrementAndGet() == 0) {
            Config.adaptiveThrottling = throttlingBefore;
        }
        for (ChunkPos chunk : chunks) {
            Long waited = LONGEST_WAIT.remove(chunk);
            if (waited != null && waited >= LONGEST_WAIT_MILLIS) {
                throw new GameTestAssertException(
                    "the main thread waited " + waited + " ms for the region");
            }
        }
    }

    private static void assertTicking(GameTestHelper helper, LevelRegionIndex index,
                                      ChunkPos chunk) {
        helper.assertTrue(index.regionForChunk(chunk) != null, "the chunk has no region owner");
        helper.assertTrue(helper.getLevel().isPositionEntityTicking(chunk.getMiddleBlockPosition(0)),
            "the chunk does not tick entities");
    }

    private static RegionTickState stateAt(LevelRegionIndex index, ChunkPos chunk) {
        Region region = index.regionForChunk(chunk);
        return region == null ? null : index.stateFor(region);
    }

    // What the server does for a player in the chunk. Returns how long it took.
    private static long need(LevelRegionIndex index, ChunkPos chunk) {
        long start = System.nanoTime();
        index.leaseChunk(chunk.toLong());
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    // Checked in release(): a failure in thenWaitUntil only makes it try again.
    private static void needInTime(LevelRegionIndex index, ChunkPos chunk) {
        LONGEST_WAIT.merge(chunk, need(index, chunk), Math::max);
    }

    private static void work() {
        work(UNIT_MILLIS);
    }

    private static void work(int millis) {
        // Tests with one worker count its turns, and a sleep can take three times as long on
        // Windows.
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        while (Config.workerThreads == 1 && System.nanoTime() < end) {
            Thread.onSpinWait();
        }
        if (Config.workerThreads == 1 || millis == 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static int[] counts(List<Integer> log) {
        int[] counts = new int[UNITS];
        synchronized (log) {
            log.forEach(unit -> counts[unit]++);
        }
        return counts;
    }

    // Each unit once per round, and always in the same order.
    private static void assertRounds(GameTestHelper helper, List<Integer> log) {
        synchronized (log) {
            for (int i = 0; i < log.size(); i++) {
                helper.assertTrue(log.get(i) == i % UNITS,
                    "step " + i + " ran unit " + log.get(i) + " instead of " + i % UNITS);
            }
        }
    }

    public static void slowBlockEntitiesDoNotHoldUpTheServer(GameTestHelper helper) {
        withOwnRegion(helper, 160, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            List<Integer> log = Collections.synchronizedList(new ArrayList<>());
            List<Long> times = Collections.synchronizedList(new ArrayList<>());
            List<LoggingTicker> tickers = IntStream.range(0, UNITS)
                .mapToObj(i -> (LoggingTicker) new LoggingTicker(i, posIn(chunk, i), log) {
                    @Override
                    public void tick() {
                        super.tick();
                        times.add(level.getGameTime());
                    }
                }).toList();
            AtomicInteger unfinished = new AtomicInteger();
            sequence.thenExecute(() -> tickers.forEach(level::addBlockEntityTicker)
            ).thenWaitUntil(() -> {
                needInTime(index, chunk);
                if (stateAt(index, chunk).isUnfinished()) {
                    unfinished.incrementAndGet();
                }
                helper.assertTrue(log.size() > UNITS * 5 / 2, "still in the first rounds");
            }).thenExecute(() -> {
                need(index, chunk);
                tickers.forEach(ticker -> ticker.removed = true);
                release(level, chunk);
                helper.assertTrue(unfinished.get() > 10,
                    "the region was behind in only " + unfinished.get() + " ticks");
                assertRounds(helper, log);
                // Hoppers tell by the time whether another one has had its tick.
                for (int i = 1; i < times.size(); i++) {
                    long passed = times.get(i) - times.get(i - 1);
                    helper.assertTrue(i % UNITS == 0 ? passed > 0L : passed == 0L, "step " + i
                        + " saw the game time " + passed + " ticks after the step before");
                }
            }).thenSucceed();
        });
    }

    // The other modes tick a whole region at once. They must not leave half a pass behind that goes
    // on when the server comes back to independent regions.
    public static void switchingModesEndsAnUnfinishedPass(GameTestHelper helper) {
        withOwnRegion(helper, 160, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            List<Integer> log = Collections.synchronizedList(new ArrayList<>());
            List<LoggingTicker> tickers = IntStream.range(0, UNITS)
                .mapToObj(i -> new LoggingTicker(i, posIn(chunk, i), log)).toList();
            int[] cut = new int[1];
            sequence.thenExecute(() -> tickers.forEach(level::addBlockEntityTicker)
            ).thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(stateAt(index, chunk).isUnfinished() && !log.isEmpty()
                    && log.size() % UNITS != 0, "not in the middle of a pass");
                cut[0] = log.size();
                Config.asyncRegionLoops = false;
            }).thenExecuteAfter(3, () -> {
                boolean unfinished = stateAt(index, chunk).isUnfinished();
                Config.asyncRegionLoops = true;
                helper.assertTrue(!unfinished, "the unfinished pass is still there");
                helper.assertTrue(log.size() > cut[0] && (log.size() - cut[0]) % UNITS == 0,
                    log.size() - cut[0] + " block entity ticks are not whole passes");
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(log.size() > cut[0] + UNITS * 5, "still in the first rounds");
            }).thenExecute(() -> {
                need(index, chunk);
                tickers.forEach(ticker -> ticker.removed = true);
                release(level, chunk);
                assertRounds(helper, log.subList(cut[0], log.size()));
            }).thenSucceed();
        });
    }

    private static BlockPos posIn(ChunkPos chunk, int unit) {
        return new BlockPos(chunk.getMinBlockX() + unit % 16, 100, chunk.getMinBlockZ() + unit / 16);
    }

    private static class LoggingTicker implements TickingBlockEntity {

        private final int unit;
        private final BlockPos pos;
        private final List<Integer> log;
        private final int millis;
        protected volatile boolean removed;

        private LoggingTicker(int unit, BlockPos pos, List<Integer> log) {
            this(unit, pos, log, UNIT_MILLIS);
        }

        private LoggingTicker(int unit, BlockPos pos, List<Integer> log, int millis) {
            this.unit = unit;
            this.pos = pos;
            this.log = log;
            this.millis = millis;
        }

        @Override
        public void tick() {
            work(this.millis);
            this.log.add(this.unit);
        }

        @Override
        public boolean isRemoved() {
            return this.removed;
        }

        @Override
        public BlockPos getPos() {
            return this.pos;
        }

        @Override
        public String getType() {
            return "tessellate:slow_test";
        }
    }

    // Between two turns of the region, the main thread moves one of its entities to another region
    // and removes another one, as a player's packet or a command would.
    public static void slowEntitiesKeepTheirRegion(GameTestHelper helper) {
        withOwnRegion(helper, 224, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            ChunkPos other = new ChunkPos(chunk.x, chunk.z + 64);
            forceTicking(level, other);
            List<SlowStand> stands = IntStream.range(0, UNITS)
                .mapToObj(i -> SlowStand.create(level, posIn(chunk, i))).toList();
            SlowStand moved = stands.get(UNITS - 1);
            SlowStand removed = stands.get(UNITS - 2);
            int[] ticksWhenRemoved = {-1};
            sequence.thenWaitUntil(() -> assertTicking(helper, index, other)
            ).thenExecute(() -> stands.forEach(level::addFreshEntity)
            ).thenWaitUntil(() -> {
                needInTime(index, chunk);
                if (ticksWhenRemoved[0] < 0 && stands.get(0).ticks.get() > removed.ticks.get()) {
                    helper.assertTrue(stateAt(index, chunk).isUnfinished(), "the pass is over");
                    ticksWhenRemoved[0] = removed.ticks.get();
                    removed.discard();
                    BlockPos target = posIn(other, 0);
                    index.leaseChunk(other.toLong());
                    moved.teleportTo(target.getX() + 0.5, target.getY(), target.getZ() + 0.5);
                    moved.home = other;
                }
                helper.assertTrue(stands.get(UNITS / 2).ticks.get() >= 4, "still in the first rounds");
            }).thenExecute(() -> {
                need(index, chunk);
                need(index, other);
                int most = stands.stream().limit(UNITS - 2).mapToInt(s -> s.ticks.get()).max().orElse(0);
                int least = stands.stream().limit(UNITS - 2).mapToInt(s -> s.ticks.get()).min().orElse(0);
                int movedTicks = moved.ticks.get();
                String strayed = stands.stream().map(s -> s.strayed).filter(s -> s != null)
                    .findFirst().orElse(null);
                stands.forEach(Entity::discard);
                release(level, chunk, other);
                helper.assertTrue(ticksWhenRemoved[0] >= 0, "never caught the region in a pass");
                helper.assertTrue(most - least <= 1,
                    "entities ticked between " + least + " and " + most + " times");
                helper.assertTrue(removed.ticks.get() == ticksWhenRemoved[0],
                    "a removed entity went on ticking");
                helper.assertTrue(strayed == null, strayed);
                helper.assertTrue(movedTicks > most * 2,
                    "in its fast new region the entity ticked only " + movedTicks + " times");
            }).thenSucceed();
        });
    }

    private static final class SlowStand extends ArmorStand {

        private final AtomicInteger ticks = new AtomicInteger();
        private volatile ChunkPos home;
        private volatile String strayed;
        private volatile int millis = UNIT_MILLIS;

        private SlowStand(ServerLevel level) {
            super(EntityType.ARMOR_STAND, level);
        }

        private static SlowStand create(ServerLevel level, BlockPos pos) {
            SlowStand stand = new SlowStand(level);
            stand.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            stand.setNoGravity(true);
            stand.home = new ChunkPos(pos);
            return stand;
        }

        @Override
        public void tick() {
            Region region = RegionThreadContext.current();
            if (region != null && !region.ownsChunk(this.home.x, this.home.z)) {
                this.strayed = "an entity in chunk " + this.home + " was ticked by " + region;
            }
            work(this.millis);
            this.ticks.incrementAndGet();
        }
    }

    // Mining, eating and open menus go by the player's own ticks.
    public static void playersTickEveryTickInASlowRegion(GameTestHelper helper,
            BiFunction<ServerLevel, String, ServerPlayer> playerFactory) {
        withOwnRegion(helper, 352, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            List<SlowStand> stands = IntStream.range(0, UNITS)
                .mapToObj(i -> SlowStand.create(level, posIn(chunk, i))).toList();
            ServerPlayer player = playerFactory.apply(level, "slow-region");
            BlockPos pos = posIn(chunk, 0);
            player.setNoGravity(true);
            int[] firstTick = new int[1];
            sequence.thenExecute(() -> {
                stands.forEach(level::addFreshEntity);
                player.teleportTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            }).thenWaitUntil(() -> {
                need(index, chunk);
                helper.assertTrue(stateAt(index, chunk).containsEntity(player), "not in the region");
                helper.assertTrue(stateAt(index, chunk).isUnfinished(), "the region is not slow yet");
                firstTick[0] = player.tickCount;
            }).thenExecuteFor(30, () -> need(index, chunk)).thenExecute(() -> {
                need(index, chunk);
                int ticks = player.tickCount - firstTick[0];
                int standTicks = stands.get(0).ticks.get();
                stands.forEach(Entity::discard);
                level.getServer().getPlayerList().remove(player);
                release(level, chunk);
                helper.assertTrue(standTicks < 12, "the region was not slow: " + standTicks);
                helper.assertTrue(ticks >= 28 && ticks <= 32,
                    "the player ticked " + ticks + " times in 30 server ticks");
            }).thenSucceed();
        });
    }

    // The ride ticks along with its player, ahead of the pass. If the player gets off before the pass
    // gets there, it has still had its tick.
    public static void aRideTicksOnceWhenItsPlayerGetsOff(GameTestHelper helper,
            BiFunction<ServerLevel, String, ServerPlayer> playerFactory) {
        withOwnRegion(helper, 640, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            List<SlowStand> stands = IntStream.range(0, UNITS)
                .mapToObj(i -> SlowStand.create(level, posIn(chunk, i))).toList();
            SlowStand first = stands.get(0);
            SlowStand ride = stands.get(UNITS - 1);
            ServerPlayer player = playerFactory.apply(level, "slow-rider");
            player.setNoGravity(true);
            int[] passes = new int[1];
            int[] rideTicks = new int[2];
            sequence.thenExecute(() -> {
                stands.forEach(level::addFreshEntity);
                player.teleportTo(ride.getX(), ride.getY(), ride.getZ());
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(stateAt(index, chunk).containsEntity(player), "not in the region");
                helper.assertTrue(player.startRiding(ride, true), "cannot ride");
            }).thenExecute(() -> rideTicks[0] = ride.ticks.get()
            ).thenExecuteFor(10, () -> needInTime(index, chunk)).thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(stateAt(index, chunk).isUnfinished(), "between two passes");
                player.stopRiding();
                rideTicks[0] = ride.ticks.get() - rideTicks[0];
                rideTicks[1] = ride.ticks.get();
                passes[0] = first.ticks.get();
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                // This starts the pass after the next, at least.
                helper.assertTrue(first.ticks.get() >= passes[0] + 2, "still in the next pass");
            }).thenExecute(() -> {
                needInTime(index, chunk);
                int after = ride.ticks.get() - rideTicks[1];
                // The one that ticks right before the ride.
                int passesSince = stands.get(UNITS - 2).ticks.get() - passes[0];
                stands.forEach(Entity::discard);
                level.getServer().getPlayerList().remove(player);
                release(level, chunk);
                helper.assertTrue(rideTicks[0] >= 9,
                    "the ride ticked " + rideTicks[0] + " times in 10 server ticks");
                helper.assertTrue(after == passesSince || after == passesSince - 1 && after > 0,
                    "the ride ticked " + after + " times in " + passesSince + " passes");
            }).thenSucceed();
        });
    }

    // Vanilla finds no block entity there on other threads. Such a call must not wait for a region
    // or stop it, which only the main thread may do.
    public static void otherThreadsLeaveRegionsAlone(GameTestHelper helper) {
        withOwnRegion(helper, 704, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            BlockPos pos = posIn(chunk, 0);
            sequence.thenExecute(() -> {
                need(index, chunk);
                RegionTickState state = stateAt(index, chunk);
                helper.assertTrue(state.tryClaim(), "the region is busy");
                Thread other = new Thread(() -> level.getBlockEntity(pos), "tessellate-test-reader");
                other.setDaemon(true);
                other.start();
                boolean waited;
                try {
                    other.join(2000);
                    waited = other.isAlive();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    waited = true;
                }
                state.release();
                release(level, chunk);
                helper.assertTrue(!waited, "a read on another thread waited for the region");
            }).thenSucceed();
        });
    }

    private static void useWorkers(int threads) {
        RegionTracker.quiesceAndDrain();
        RegionWorkers.stop();
        Config.workerThreads = threads;
        RegionWorkers.start();
    }

    // None of them can be stopped before the main thread needs the next.
    public static void slowRegionsTakeTurnsOnOneWorker(GameTestHelper helper) {
        withOwnRegion(helper, 160, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            int workers = Config.workerThreads;
            List<ChunkPos> chunks = List.of(chunk, new ChunkPos(chunk.x, chunk.z + 64),
                new ChunkPos(chunk.x, chunk.z + 128));
            chunks.forEach(other -> forceTicking(level, other));
            List<Integer> log = Collections.synchronizedList(new ArrayList<>());
            List<LoggingTicker> tickers = IntStream.range(0, chunks.size())
                .mapToObj(i -> new LoggingTicker(i, posIn(chunks.get(i), i), log, 60)).toList();
            int[] unsentFor = new int[chunks.size()];
            int[] longestUnsent = new int[1];
            sequence.thenWaitUntil(() -> {
                for (ChunkPos other : chunks) {
                    assertTicking(helper, index, other);
                }
            }).thenExecute(() -> {
                useWorkers(1);
                tickers.forEach(level::addBlockEntityTicker);
            }).thenWaitUntil(() -> {
                for (int i = 0; i < chunks.size(); i++) {
                    need(index, chunks.get(i));
                    if (hasUnsentChanges(level, chunks.get(i))) {
                        longestUnsent[0] = Math.max(longestUnsent[0], ++unsentFor[i]);
                    } else {
                        unsentFor[i] = 0;
                        toggleBlock(level, chunks.get(i));
                    }
                }
                // Not in a number of server ticks: the worker may get no processor for a while.
                helper.assertTrue(log.size() >= 36, "still in the first turns");
            }).thenExecute(() -> {
                chunks.forEach(other -> need(index, other));
                tickers.forEach(ticker -> ticker.removed = true);
                useWorkers(workers);
                release(level, chunks.toArray(ChunkPos[]::new));
                int[] counts = counts(log);
                for (int i = 0; i < chunks.size(); i++) {
                    helper.assertTrue(counts[i] >= 10, "the regions ticked " + counts[0] + ", "
                        + counts[1] + " and " + counts[2] + " times");
                }
                helper.assertTrue(longestUnsent[0] <= 1, "a block change was not sent to players for "
                    + longestUnsent[0] + " ticks");
            }).thenSucceed();
        });
    }

    // The main thread waits for a region with players, and not for the others. So the region makes
    // no room for them.
    public static void aNeededRegionGoesFirst(GameTestHelper helper) {
        withOwnRegion(helper, 2560, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            int workers = Config.workerThreads;
            List<ChunkPos> others = IntStream.rangeClosed(1, 8)
                .mapToObj(i -> new ChunkPos(chunk.x, chunk.z + 64 * i)).toList();
            others.forEach(other -> forceTicking(level, other));
            List<LoggingTicker> slow = others.stream()
                .flatMap(other -> slowTickers(other).stream()).toList();
            List<Integer> log = Collections.synchronizedList(new ArrayList<>());
            List<LoggingTicker> needed = IntStream.range(0, 3)
                .mapToObj(i -> new LoggingTicker(i, posIn(chunk, i), log)).toList();
            sequence.thenWaitUntil(() -> {
                for (ChunkPos other : others) {
                    assertTicking(helper, index, other);
                }
            }).thenExecute(() -> {
                useWorkers(1);
                needed.forEach(level::addBlockEntityTicker);
                slow.forEach(level::addBlockEntityTicker);
                // Loading their chunks needed the other regions, which counts for a second.
            }).thenExecuteFor(60, () -> need(index, chunk)).thenExecute(log::clear
            ).thenExecuteFor(40, () -> need(index, chunk)).thenExecute(() -> {
                need(index, chunk);
                int ticks = log.size() / needed.size();
                slow.forEach(ticker -> ticker.removed = true);
                needed.forEach(ticker -> ticker.removed = true);
                useWorkers(workers);
                List<ChunkPos> all = new ArrayList<>(others);
                all.add(chunk);
                release(level, all.toArray(ChunkPos[]::new));
                helper.assertTrue(ticks >= 36,
                    "the region ticked only " + ticks + " times in 40 server ticks");
            }).thenSucceed();
        });
    }

    // A sub-level's plot and the place it is in, far apart. The main thread changes both before the
    // level ticks, so it waits for their region, and for no other.
    public static void onlyLinkedRegionsAreWaitedFor(GameTestHelper helper) {
        withOwnRegion(helper, 6400, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            ChunkPos plot = new ChunkPos(chunk.x, chunk.z + 64);
            ChunkPos other = new ChunkPos(chunk.x, chunk.z + 128);
            forceTicking(level, plot);
            forceTicking(level, other);
            CountDownLatch done = new CountDownLatch(1);
            LoggingTicker linked = new LoggingTicker(0, posIn(plot, 0),
                Collections.synchronizedList(new ArrayList<>()), 100);
            LoggingTicker unlinked = new LoggingTicker(0, posIn(other, 0),
                Collections.synchronizedList(new ArrayList<>())) {
                @Override
                public void tick() {
                    awaitLatch(done);
                }
            };
            RegionLinks.register(LINKED_CHUNKS);
            sequence.thenWaitUntil(() -> {
                assertTicking(helper, index, plot);
                assertTicking(helper, index, other);
            }).thenExecute(() -> {
                linkedChunks = List.of(plot, chunk);
                RegionLinks.update(level);
                level.addBlockEntityTicker(linked);
                level.addBlockEntityTicker(unlinked);
            }).thenWaitUntil(() -> helper.assertTrue(stateAt(index, chunk).isInFlight()
                && stateAt(index, other).isInFlight(), "a region is not running")
            ).thenExecute(() -> {
                boolean joined = index.regionForChunk(chunk) == index.regionForChunk(plot);
                RegionLinks.lease(level);
                boolean linkedIdle = !stateAt(index, chunk).isInFlight();
                boolean otherIdle = !stateAt(index, other).isInFlight();
                done.countDown();
                RegionLinks.leaseAll(level);
                boolean allIdle = !stateAt(index, other).isInFlight();
                linked.removed = true;
                unlinked.removed = true;
                linkedChunks = List.of();
                RegionLinks.lease(level);
                RegionLinks.update(level);
                boolean apart = index.regionForChunk(chunk) != index.regionForChunk(plot);
                release(level, chunk, plot, other);
                helper.assertTrue(joined, "the linked chunks are in two regions");
                helper.assertTrue(linkedIdle, "the linked region still runs");
                helper.assertTrue(!otherIdle, "the main thread waited for another region");
                helper.assertTrue(allIdle, "the main thread did not wait for every region");
                helper.assertTrue(apart, "the region did not split");
            }).thenSucceed();
        });
    }

    // One link between the two, while there are any.
    private static List<ChunkPos> linkedChunks = List.of();
    private static final RegionLinks.Source LINKED_CHUNKS = (level, sectionShift, links) -> {
        if (level.dimension() == Level.OVERWORLD && !linkedChunks.isEmpty()) {
            links.accept(new RegionLink(linkedChunks, cellsOf(linkedChunks.get(0), sectionShift),
                cellsOf(linkedChunks.get(1), sectionShift)));
        }
    };

    private static RegionLink.Cells cellsOf(ChunkPos chunk, int sectionShift) {
        return RegionLink.Cells.ofBlocks(chunk.getMinBlockX(), chunk.getMinBlockZ(),
            chunk.getMaxBlockX(), chunk.getMaxBlockZ(), sectionShift);
    }

    private static void toggleBlock(ServerLevel level, ChunkPos chunk) {
        BlockPos pos = chunk.getBlockAt(8, 100, 8);
        level.setBlock(pos, (level.getBlockState(pos).isAir() ? Blocks.STONE : Blocks.AIR)
            .defaultBlockState(), 2);
    }

    private static boolean hasUnsentChanges(ServerLevel level, ChunkPos chunk) {
        try {
            var holderAt = ChunkMap.class.getDeclaredMethod("getVisibleChunkIfPresent", long.class);
            holderAt.setAccessible(true);
            var changed = ChunkHolder.class.getDeclaredField("hasChangedSections");
            changed.setAccessible(true);
            return changed.getBoolean(holderAt.invoke(level.getChunkSource().chunkMap, chunk.toLong()));
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // A region that is fast enough by itself, but has to make room for something else at times.
    public static void playersTickWhenTheirRegionMakesRoom(GameTestHelper helper,
            BiFunction<ServerLevel, String, ServerPlayer> playerFactory) {
        withOwnRegion(helper, 160, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            int workers = Config.workerThreads;
            List<SlowStand> stands = IntStream.range(0, 3)
                .mapToObj(i -> SlowStand.create(level, posIn(chunk, i))).toList();
            ServerPlayer player = playerFactory.apply(level, "crowded-region");
            BlockPos pos = posIn(chunk, 0);
            player.setNoGravity(true);
            int[] firstTick = new int[1];
            int[] tick = new int[1];
            int[] lastTick = new int[1];
            int[] inRegion = new int[1];
            sequence.thenExecute(() -> {
                useWorkers(1);
                stands.forEach(level::addFreshEntity);
                player.teleportTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            }).thenWaitUntil(() -> {
                need(index, chunk);
                helper.assertTrue(stateAt(index, chunk).containsEntity(player), "not in the region");
            }).thenExecuteFor(5, player.connection::tick
            ).thenExecute(() -> {
                player.connection.tick();
                firstTick[0] = player.tickCount;
                lastTick[0] = player.tickCount;
            }).thenExecuteFor(40, () -> {
                // The region goes first, makes room, and is taken back before it can go on.
                CountDownLatch takenBack = new CountDownLatch(1);
                if (tick[0]++ % 5 == 0) {
                    RegionWorkers.submit(() -> awaitLatch(takenBack), failure -> { });
                }
                need(index, chunk);
                inRegion[0] += player.tickCount - lastTick[0];
                player.connection.tick();
                lastTick[0] = player.tickCount;
                takenBack.countDown();
            }).thenExecute(() -> {
                player.connection.tick();
                int ticks = player.tickCount - firstTick[0];
                stands.forEach(Entity::discard);
                level.getServer().getPlayerList().remove(player);
                useWorkers(workers);
                release(level, chunk);
                helper.assertTrue(ticks >= 40 && ticks <= 41,
                    "the player ticked " + ticks + " times in 40 server ticks");
                // A busy computer may not get to the worker in time once or twice.
                helper.assertTrue(inRegion[0] >= 36,
                    "its region ticked the player only " + inRegion[0] + " times");
            }).thenSucceed();
        });
    }

    // Something else keeps the only worker for whole server ticks.
    public static void playersTickWithoutAFreeWorker(GameTestHelper helper,
            BiFunction<ServerLevel, String, ServerPlayer> playerFactory) {
        withOwnRegion(helper, 160, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            int workers = Config.workerThreads;
            ServerPlayer player = playerFactory.apply(level, "no-worker");
            ServerPlayer leaver = playerFactory.apply(level, "no-worker-left");
            BlockPos pos = posIn(chunk, 0);
            ChunkPos elsewhere = new ChunkPos(chunk.x + 64, chunk.z);
            forceTicking(level, elsewhere);
            player.setNoGravity(true);
            leaver.setNoGravity(true);
            List<Integer> counts = new ArrayList<>();
            int[] leaverTicks = new int[1];
            CountDownLatch[] freed = { new CountDownLatch(0) };
            Runnable takeWorker = () -> {
                freed[0].countDown();
                CountDownLatch taken = new CountDownLatch(1);
                CountDownLatch free = new CountDownLatch(1);
                freed[0] = free;
                RegionWorkers.submit(() -> {
                    taken.countDown();
                    awaitLatch(free);
                }, failure -> { });
                awaitLatch(taken);
            };
            sequence.thenExecute(() -> {
                useWorkers(1);
                player.teleportTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
                leaver.teleportTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            }).thenWaitUntil(() -> {
                need(index, chunk);
                helper.assertTrue(stateAt(index, chunk).containsEntity(player)
                    && stateAt(index, chunk).containsEntity(leaver), "not in the region");
                helper.assertTrue(index.regionForChunk(elsewhere) != null
                    && index.regionForChunk(elsewhere) != index.regionForChunk(chunk),
                    "there is no other region");
            }).thenExecute(() -> {
                need(index, chunk);
                counts.add(player.tickCount);
                takeWorker.run();
            }).thenExecuteFor(6, () -> {
                player.connection.tick();
                counts.add(player.tickCount);
                takeWorker.run();
            }).thenExecute(() -> {
                // Whoever has left by now ticks in another region, perhaps at this moment.
                int before = leaver.tickCount;
                leaver.moveTo(posIn(elsewhere, 0).getCenter());
                player.connection.tick();
                leaverTicks[0] = leaver.tickCount - before;
                freed[0].countDown();
                need(index, chunk);
                level.getServer().getPlayerList().remove(player);
                level.getServer().getPlayerList().remove(leaver);
                useWorkers(workers);
                level.setChunkForced(elsewhere.x, elsewhere.z, false);
                release(level, chunk);
                List<Integer> steps = IntStream.range(2, counts.size())
                    .mapToObj(i -> counts.get(i) - counts.get(i - 1)).toList();
                helper.assertTrue(steps.stream().allMatch(step -> step == 1),
                    "the player ticked this often in each server tick: " + steps);
                helper.assertTrue(leaverTicks[0] == 0, "it ticked a player who had left");
            }).thenSucceed();
        });
    }

    // The regions around a player who travels grow, shrink and merge.
    public static void playersTickWhileTheyTravel(GameTestHelper helper,
            BiFunction<ServerLevel, String, ServerPlayer> playerFactory) {
        withOwnRegion(helper, 2048, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            ServerPlayer player = playerFactory.apply(level, "traveller");
            BlockPos pos = posIn(chunk, 0);
            player.setNoGravity(true);
            List<Integer> counts = new ArrayList<>();
            sequence.thenExecute(() ->
                player.teleportTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5)
            ).thenWaitUntil(() -> {
                need(index, chunk);
                helper.assertTrue(stateAt(index, chunk).containsEntity(player), "not in the region");
            }).thenExecuteFor(300, () -> {
                player.connection.tick();
                counts.add(player.tickCount);
                player.moveTo(player.getX() + 2.0, player.getY(), player.getZ());
                level.getChunkSource().move(player);
            }).thenExecute(() -> {
                need(index, chunk);
                level.getServer().getPlayerList().remove(player);
                release(level, chunk);
                List<Integer> steps = IntStream.range(1, counts.size())
                    .mapToObj(i -> counts.get(i) - counts.get(i - 1)).toList();
                helper.assertTrue(steps.stream().allMatch(step -> step == 1),
                    "the player ticked this often in each server tick: " + steps);
            }).thenSucceed();
        });
    }

    // Merely collecting that many takes longer than the region may run, however fast the computer.
    public static void aFloodOfScheduledTicksKeepsMoving(GameTestHelper helper) {
        withOwnRegion(helper, 160, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            int workers = Config.workerThreads;
            ChunkPos other = new ChunkPos(chunk.x, chunk.z + 64);
            forceTicking(level, other);
            List<Integer> log = Collections.synchronizedList(new ArrayList<>());
            List<LoggingTicker> tickers = IntStream.range(0, UNITS)
                .mapToObj(i -> new LoggingTicker(i, posIn(other, i), log)).toList();
            int[] serverTicks = new int[1];
            double budget = Config.regionBudgetMillis;
            double target = Config.targetTickMillis;
            BlockPos last = chunk.getBlockAt(15, 40 + 255, 15);
            BooleanSupplier ticksLeft = () -> level.getChunk(chunk.x, chunk.z).getBlockTicks()
                .count() > 0 || level.getBlockTicks().willTickThisTick(last, Blocks.STONE);
            sequence.thenWaitUntil(() -> assertTicking(helper, index, other)).thenExecute(() -> {
                useWorkers(1);
                Config.regionBudgetMillis = 1.0;
                Config.targetTickMillis = 5.0;
                tickers.forEach(level::addBlockEntityTicker);
                need(index, chunk);
                for (int i = 0; i < 65_536; i++) {
                    level.scheduleTick(chunk.getBlockAt(i & 15, 40 + (i >> 8), i >> 4 & 15),
                        Blocks.STONE, 1);
                }
            }).thenWaitUntil(() -> {
                need(index, other);
                need(index, chunk);
                helper.assertTrue(!ticksLeft.getAsBoolean() || ++serverTicks[0] >= 500,
                    "there are ticks left");
            }).thenExecute(() -> {
                need(index, other);
                need(index, chunk);
                boolean left = ticksLeft.getAsBoolean();
                tickers.forEach(ticker -> ticker.removed = true);
                useWorkers(workers);
                Config.regionBudgetMillis = budget;
                Config.targetTickMillis = target;
                release(level, chunk, other);
                helper.assertTrue(!left, "scheduled ticks are left after 500 server ticks");
                helper.assertTrue(!log.isEmpty(), "the other region got no turn");
            }).thenSucceed();
        });
    }

    // Vanilla takes all ticks that are due out of their chunks before the first one runs. A region
    // that stops in between has to answer as if it were still at it.
    public static void slowScheduledTicksAllRunInOrder(GameTestHelper helper) {
        withOwnRegion(helper, 416, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            List<Integer> log = Collections.synchronizedList(new ArrayList<>());
            int[] cutShort = {0};
            BlockPos nextToLast = posIn(chunk, UNITS - 2);
            int[] saved = new int[2];
            sequence.thenExecute(() -> {
                for (int i = 0; i < UNITS; i++) {
                    BlockPos pos = posIn(chunk, i);
                    level.setBlock(pos, Blocks.BARREL.defaultBlockState(), 2);
                    level.setBlockEntity(new LoggingBarrel(i, pos, log, posIn(chunk, UNITS - 1)));
                    level.scheduleTick(pos, Blocks.BARREL, 2);
                }
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                int done = log.size();
                if (done > 0 && done < UNITS - 1) {
                    cutShort[0]++;
                    if (cutShort[0] == 1) {
                        saved[0] = UNITS - done;
                        saved[1] = savedDelays(level, chunk).size();
                        scheduleAgainIfDue(level, nextToLast);
                    }
                }
                helper.assertTrue(done >= UNITS, "not all ticks have run");
            }).thenExecuteFor(20, () -> needInTime(index, chunk)
            ).thenExecute(() -> {
                need(index, chunk);
                for (int i = 0; i < UNITS; i++) {
                    level.removeBlock(posIn(chunk, i), false);
                }
                release(level, chunk);
                helper.assertTrue(cutShort[0] > 2, "the drain was cut short " + cutShort[0] + " times");
                List<Integer> once = log.stream().filter(unit -> unit < UNITS - 2).toList();
                helper.assertTrue(once.equals(IntStream.range(0, UNITS - 2).boxed().toList()),
                    "the ticks did not run once each and in order: " + once);
                int[] counts = counts(log);
                helper.assertTrue(counts[UNITS - 1] == 2,
                    "a tick scheduled again before it ran did not run twice: " + counts[UNITS - 1]);
                helper.assertTrue(counts[UNITS - 2] == 2,
                    "a tick scheduled again while the region had stopped ran " + counts[UNITS - 2]
                        + " times instead of twice");
                // And the last one, which the first has scheduled again.
                helper.assertTrue(saved[1] == saved[0] + 1, "with " + saved[0]
                    + " ticks still to run and one for later, " + saved[1] + " were saved");
            }).thenSucceed();
        });
    }

    // As a button that is let go and pressed again, while its tick is due but has not run.
    private static void scheduleAgainIfDue(ServerLevel level, BlockPos barrel) {
        if (!level.getBlockTicks().hasScheduledTick(barrel, Blocks.BARREL)
            && level.getBlockTicks().willTickThisTick(barrel, Blocks.BARREL)) {
            level.scheduleTick(barrel, Blocks.BARREL, 1);
        }
    }

    private static List<Integer> savedDelays(ServerLevel level, ChunkPos chunk) {
        return ChunkSerializer.write(level, level.getChunk(chunk.x, chunk.z))
            .getList("block_ticks", Tag.TAG_COMPOUND).stream()
            .map(tick -> ((CompoundTag) tick).getInt("t")).toList();
    }

    // Repeaters do that whenever something changes beside them, also beside a region.
    public static void aLookAtScheduledTicksStopsTheirRegion(GameTestHelper helper) {
        withOwnRegion(helper, 5376, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            List<Integer> log = Collections.synchronizedList(new ArrayList<>());
            long[] waited = new long[1];
            sequence.thenExecute(() -> {
                need(index, chunk);
                for (int i = 0; i < UNITS; i++) {
                    int unit = i;
                    CallbackBarrel.place(level, posIn(chunk, i), () -> {
                        work();
                        log.add(unit);
                    });
                    level.scheduleTick(posIn(chunk, i), Blocks.BARREL, 2);
                }
                // The region runs on while nobody needs it.
            }).thenWaitUntil(() -> helper.assertTrue(!log.isEmpty(), "no tick has run")
            ).thenExecute(() -> {
                long start = System.nanoTime();
                level.getBlockTicks().willTickThisTick(posIn(chunk, 0), Blocks.BARREL);
                waited[0] = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                need(index, chunk);
                for (int i = 0; i < UNITS; i++) {
                    level.removeBlock(posIn(chunk, i), false);
                }
                release(level, chunk);
                helper.assertTrue(waited[0] < LONGEST_WAIT_MILLIS,
                    "the main thread waited " + waited[0] + " ms for an answer");
            }).thenSucceed();
        });
    }

    // Even if the players alone take the region's whole time.
    public static void aRegionWithASlowRideGetsOn(GameTestHelper helper,
            BiFunction<ServerLevel, String, ServerPlayer> playerFactory) {
        withOwnRegion(helper, 5120, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            BlockPos barrel = posIn(chunk, 1);
            SlowStand ride = SlowStand.create(level, posIn(chunk, 0));
            ServerPlayer player = playerFactory.apply(level, "slow-ride");
            player.setNoGravity(true);
            AtomicInteger rounds = new AtomicInteger();
            LoggingTicker counter = new LoggingTicker(0, posIn(chunk, 2), new ArrayList<>(), 0) {
                @Override
                public void tick() {
                    rounds.incrementAndGet();
                }
            };
            sequence.thenExecute(() -> {
                level.addFreshEntity(ride);
                player.teleportTo(ride.getX(), ride.getY(), ride.getZ());
                level.addBlockEntityTicker(counter);
                CallbackBarrel.place(level, barrel, () -> work(100));
            }).thenWaitUntil(() -> {
                need(index, chunk);
                helper.assertTrue(stateAt(index, chunk).containsEntity(player), "not in the region");
                helper.assertTrue(player.startRiding(ride, true), "cannot ride");
            }).thenExecute(() -> {
                ride.millis = 60;
                level.scheduleTick(barrel, Blocks.BARREL, 1);
                rounds.set(0);
            }).thenExecuteFor(40, () -> need(index, chunk)).thenExecute(() -> {
                player.stopRiding();
                level.getServer().getPlayerList().remove(player);
                ride.discard();
                counter.removed = true;
                level.removeBlock(barrel, false);
                release(level, chunk);
                helper.assertTrue(rounds.get() >= 5,
                    "the rest of the region ticked " + rounds.get() + " times in 40 server ticks");
            }).thenSucceed();
        });
    }

    // Something needs it in every server tick before it gets its turn, and that always ends the
    // turn before. A block entity here takes a whole turn, and each half of them takes two.
    public static void aThrottledRegionLeavesNothingOut(GameTestHelper helper) {
        withOwnRegion(helper, 4864, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            ChunkPos edge = edgeOf(level, index, chunk);
            BlockPos barrel = posIn(edge, 0);
            List<Integer> log = Collections.synchronizedList(new ArrayList<>());
            List<LoggingTicker> tickers = IntStream.range(0, 4)
                .mapToObj(i -> new LoggingTicker(i, posIn(chunk, i), log, 60)).toList();
            AtomicBoolean done = new AtomicBoolean();
            int maxDivisor = Config.maxTickDivisor;
            sequence.thenExecute(() -> {
                Config.adaptiveThrottling = true;
                Config.maxTickDivisor = 2;
                tickers.forEach(level::addBlockEntityTicker);
            }).thenWaitUntil(() -> {
                need(index, chunk);
                helper.assertTrue(index.regionForChunk(chunk).tickDivisor() == 2, "not throttled");
                helper.assertTrue(level.isPositionEntityTicking(new ChunkPos(edge.x - 1, edge.z)
                    .getMiddleBlockPosition(0)), "the chunks beside it do not tick yet");
            }).thenExecute(() -> {
                CallbackBarrel.place(level, barrel, () -> {
                    index.leaseChunk(chunk.toLong());
                    if (!done.get()) {
                        level.scheduleTick(barrel, Blocks.BARREL, 1);
                    }
                });
                level.scheduleTick(barrel, Blocks.BARREL, 1);
                log.clear();
            }).thenWaitUntil(() ->
                helper.assertTrue(log.size() >= 32, log.size() + " have ticked")
            ).thenExecute(() -> {
                need(index, chunk);
                done.set(true);
                Config.maxTickDivisor = maxDivisor;
                tickers.forEach(ticker -> ticker.removed = true);
                level.removeBlock(barrel, false);
                unforceUpTo(level, chunk, edge);
                release(level, chunk);
                IntSummaryStatistics counts = Arrays.stream(counts(log)).limit(tickers.size())
                    .summaryStatistics();
                helper.assertTrue(counts.getMin() >= counts.getMax() / 2, "some block entities "
                    + "ticked " + counts.getMin() + " times and others " + counts.getMax());
            }).thenSucceed();
        });
    }

    // A barrel's scheduled tick calls recheckOpen.
    private static final class LoggingBarrel extends BarrelBlockEntity {

        private final int unit;
        private final List<Integer> log;
        private final BlockPos last;

        private LoggingBarrel(int unit, BlockPos pos, List<Integer> log, BlockPos last) {
            super(pos, Blocks.BARREL.defaultBlockState());
            this.unit = unit;
            this.log = log;
            this.last = last;
        }

        @Override
        public void recheckOpen() {
            work();
            this.log.add(this.unit);
            if (this.unit == 0) {
                // As vanilla does: the last tick is due in this same drain, and this is a new one.
                this.level.scheduleTick(this.last, Blocks.BARREL, 1);
            }
        }
    }

    public static void slowBlockEventsAllRunInOrder(GameTestHelper helper) {
        withOwnRegion(helper, 480, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            List<Integer> log = Collections.synchronizedList(new ArrayList<>());
            AtomicInteger ranOn = new AtomicInteger();
            AtomicReference<RegionThreadContext.Binding> hadToStopIn = new AtomicReference<>();
            sequence.thenExecute(() -> {
                for (int i = 0; i < UNITS; i++) {
                    BlockPos pos = posIn(chunk, i);
                    level.setBlock(pos, Blocks.BELL.defaultBlockState(), 2);
                    level.setBlockEntity(new LoggingBell(i, pos, log, ranOn, hadToStopIn));
                    level.blockEvent(pos, Blocks.BELL, 1, 0);
                }
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(log.size() >= UNITS, "not all block events have run");
            }).thenExecuteFor(5, () -> needInTime(index, chunk)
            ).thenExecute(() -> {
                need(index, chunk);
                for (int i = 0; i < UNITS; i++) {
                    level.removeBlock(posIn(chunk, i), false);
                }
                release(level, chunk);
                helper.assertTrue(log.equals(IntStream.range(0, UNITS).boxed().toList()),
                    "the block events ran as " + log);
                helper.assertTrue(ranOn.get() <= 1,
                    ranOn.get() + " block events began when the region had to stop");
            }).thenSucceed();
        });
    }

    private static final class LoggingBell extends BellBlockEntity {

        private final int unit;
        private final List<Integer> log;
        private final AtomicInteger ranOn;
        // The run in which the last event ended with the region having to stop. A region can have two
        // in one server tick, and always does at least one event in each.
        private final AtomicReference<RegionThreadContext.Binding> hadToStopIn;

        private LoggingBell(int unit, BlockPos pos, List<Integer> log, AtomicInteger ranOn,
                            AtomicReference<RegionThreadContext.Binding> hadToStopIn) {
            super(pos, Blocks.BELL.defaultBlockState());
            this.unit = unit;
            this.log = log;
            this.ranOn = ranOn;
            this.hadToStopIn = hadToStopIn;
        }

        @Override
        public boolean triggerEvent(int id, int param) {
            // It may also have been told to stop just now.
            RegionThreadContext.Binding run = RegionThreadContext.currentBinding();
            if (run != null && this.hadToStopIn.get() == run) {
                this.ranOn.incrementAndGet();
            }
            work();
            this.log.add(this.unit);
            this.hadToStopIn.set(RegionWorkers.shouldStop() ? run : null);
            return true;
        }
    }

    // Two slow regions become one and part again, each time in the middle of a pass.
    public static void slowRegionsMergeAndSplit(GameTestHelper helper) {
        withOwnRegion(helper, 544, (index, chunk, sequence) -> {
            int cell = 1 << index.regionizer().sectionShift();
            int apart = (index.regionizer().mergeRadius() + 1) * cell;
            ServerLevel level = helper.getLevel();
            ChunkPos other = new ChunkPos(chunk.x + apart, chunk.z);
            ChunkPos bridge = new ChunkPos(chunk.x + cell, chunk.z);
            forceTicking(level, other);
            List<LoggingTicker> tickers = new ArrayList<>();
            List<Integer> log = Collections.synchronizedList(new ArrayList<>());
            Runnable needBoth = () -> {
                needInTime(index, chunk);
                needInTime(index, other);
            };
            sequence.thenWaitUntil(() -> {
                assertTicking(helper, index, other);
                helper.assertTrue(index.regionForChunk(chunk) != index.regionForChunk(other),
                    "the regions are one already");
            }).thenExecute(() -> {
                for (int i = 0; i < UNITS; i++) {
                    LoggingTicker ticker = new LoggingTicker(i, posIn(i % 2 == 0 ? chunk : other, i), log);
                    tickers.add(ticker);
                    level.addBlockEntityTicker(ticker);
                }
            }).thenExecuteFor(15, needBoth).thenWaitUntil(() -> {
                needBoth.run();
                helper.assertTrue(stateAt(index, chunk).isUnfinished()
                    || stateAt(index, other).isUnfinished(), "neither region is in a pass");
            }).thenExecute(() ->
                level.setChunkForced(bridge.x, bridge.z, true)
            ).thenWaitUntil(() -> {
                needBoth.run();
                helper.assertTrue(index.regionForChunk(chunk) == index.regionForChunk(other),
                    "the regions did not merge");
            }).thenExecuteFor(25, needBoth).thenExecute(() ->
                level.setChunkForced(bridge.x, bridge.z, false)
            ).thenWaitUntil(() -> {
                needBoth.run();
                helper.assertTrue(index.regionForChunk(chunk) != index.regionForChunk(other),
                    "the regions did not split");
            }).thenExecuteFor(25, needBoth).thenExecute(() -> {
                needBoth.run();
                tickers.forEach(ticker -> ticker.removed = true);
                release(level, chunk, other);
                int[] counts = counts(log);
                for (int side = 0; side < 2; side++) {
                    int first = side;
                    int[] ofSide = IntStream.range(0, UNITS).filter(i -> i % 2 == first)
                        .map(i -> counts[i]).toArray();
                    int most = IntStream.of(ofSide).max().orElse(0);
                    int least = IntStream.of(ofSide).min().orElse(0);
                    helper.assertTrue(least >= 1 && most - least <= 1,
                        "block entities ticked between " + least + " and " + most + " times");
                }
            }).thenSucceed();
        });
    }

    // A redstone torch that switches itself off and on through a repeater, six game ticks each, and
    // a sticky piston next to it that moves a block.
    private static final class Circuit implements TickingBlockEntity {

        private static final int CYCLE = 12;

        private final ServerLevel level;
        private final BlockPos start;
        // One entry for every tick of the region.
        private final List<String> states = Collections.synchronizedList(new ArrayList<>());
        private volatile boolean removed;

        private Circuit(ServerLevel level, BlockPos start) {
            this.level = level;
            this.start = start;
        }

        private BlockPos at(int x, int z) {
            return this.start.offset(x, 0, z);
        }

        private void build() {
            for (int x = -1; x <= 5; x++) {
                for (int z = -1; z <= 3; z++) {
                    this.level.setBlockAndUpdate(at(x, z).below(), Blocks.STONE.defaultBlockState());
                }
            }
            this.level.setBlockAndUpdate(at(0, 0), Blocks.STONE.defaultBlockState());
            this.level.setBlockAndUpdate(at(3, 0), Blocks.STONE.defaultBlockState());
            this.level.setBlockAndUpdate(at(2, 0), Blocks.STICKY_PISTON.defaultBlockState()
                .setValue(PistonBaseBlock.FACING, Direction.EAST));
            this.level.setBlockAndUpdate(at(1, 2), Blocks.REDSTONE_WIRE.defaultBlockState());
            this.level.setBlockAndUpdate(at(0, 2), Blocks.REDSTONE_WIRE.defaultBlockState());
            this.level.setBlockAndUpdate(at(0, 1), Blocks.REDSTONE_WIRE.defaultBlockState());
            this.level.setBlockAndUpdate(at(1, 1), Blocks.REPEATER.defaultBlockState()
                .setValue(RepeaterBlock.FACING, Direction.NORTH).setValue(RepeaterBlock.DELAY, 2));
            this.level.setBlockAndUpdate(at(1, 0), Blocks.REDSTONE_WALL_TORCH.defaultBlockState()
                .setValue(RedstoneWallTorchBlock.FACING, Direction.EAST));
            this.level.addBlockEntityTicker(this);
        }

        private boolean torchLit() {
            BlockState torch = this.level.getBlockState(at(1, 0));
            return torch.is(Blocks.REDSTONE_WALL_TORCH) && torch.getValue(RedstoneWallTorchBlock.LIT);
        }

        private boolean extended() {
            BlockState piston = this.level.getBlockState(at(2, 0));
            return piston.is(Blocks.STICKY_PISTON) && piston.getValue(PistonBaseBlock.EXTENDED);
        }

        // Where the piston has its block when it is not moving.
        private boolean holdsItsBlock() {
            BlockState inFront = this.level.getBlockState(at(3, 0));
            return extended() || inFront.is(Blocks.STONE) || inFront.is(Blocks.MOVING_PISTON);
        }

        private String moving(BlockPos pos) {
            return this.level.getBlockEntity(pos) instanceof PistonMovingBlockEntity piston
                ? "moving " + piston.getProgress(1.0F)
                : this.level.getBlockState(pos).getBlock().getDescriptionId();
        }

        @Override
        public void tick() {
            this.states.add("torch " + torchLit() + ", repeater "
                + this.level.getBlockState(at(1, 1)).getValue(RepeaterBlock.POWERED)
                + ", piston " + extended() + ", " + moving(at(3, 0)) + ", " + moving(at(4, 0)));
        }

        // From the first time the torch comes back on, as the start depends on when it was built.
        private List<String> cycles(int count) {
            synchronized (this.states) {
                int from = 1;
                while (from < this.states.size() && !(this.states.get(from).startsWith("torch true")
                        && this.states.get(from - 1).startsWith("torch false"))) {
                    from++;
                }
                int to = from + count * CYCLE;
                return to > this.states.size() ? List.of()
                    : List.copyOf(this.states.subList(from, to));
            }
        }

        @Override
        public boolean isRemoved() {
            return this.removed;
        }

        @Override
        public BlockPos getPos() {
            return this.start;
        }

        @Override
        public String getType() {
            return "tessellate:circuit_test";
        }
    }

    // The same circuit in a region that keeps up and in one that does not. It has to go through the
    // same states, only more slowly.
    public static void redstoneStaysInStepInASlowRegion(GameTestHelper helper) {
        withOwnRegion(helper, 1024, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            ChunkPos other = new ChunkPos(chunk.x, chunk.z + 64);
            List<ChunkPos> around = around(chunk);
            List<ChunkPos> aroundOther = around(other);
            around.forEach(pos -> level.setChunkForced(pos.x, pos.z, true));
            aroundOther.forEach(pos -> forceTicking(level, pos));
            Circuit slow = new Circuit(level, chunk.getBlockAt(5, 110, 5));
            Circuit usual = new Circuit(level, other.getBlockAt(5, 110, 5));
            List<LoggingTicker> tickers = slowTickers(chunk);
            int[] unfinished = new int[1];
            sequence.thenWaitUntil(() -> {
                around.forEach(pos -> assertTicking(helper, index, pos));
                aroundOther.forEach(pos -> assertTicking(helper, index, pos));
            }).thenExecute(() -> {
                tickers.forEach(level::addBlockEntityTicker);
                slow.build();
                usual.build();
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                need(index, other);
                if (stateAt(index, chunk).isUnfinished()) {
                    unfinished[0]++;
                }
                helper.assertTrue(!slow.cycles(3).isEmpty() || slow.states.size() > 10 * Circuit.CYCLE,
                    "the slow circuit is still running");
                helper.assertTrue(!usual.cycles(3).isEmpty(), "the usual circuit is still running");
            }).thenExecute(() -> {
                need(index, chunk);
                tickers.forEach(ticker -> ticker.removed = true);
                slow.removed = true;
                usual.removed = true;
                Stream.concat(around.stream(), aroundOther.stream()).forEach(
                    pos -> level.setChunkForced(pos.x, pos.z, false));
                release(level, chunk);
                helper.assertTrue(unfinished[0] > 20,
                    "the region was behind in only " + unfinished[0] + " ticks");
                List<String> expected = usual.cycles(3);
                List<String> actual = slow.cycles(3);
                for (int i = 0; i < expected.size(); i++) {
                    helper.assertTrue(i < actual.size() && expected.get(i).equals(actual.get(i)),
                        "tick " + i + " of the slow circuit was "
                            + (i < actual.size() ? actual.get(i) : "missing")
                            + " instead of " + expected.get(i));
                }
            }).thenSucceed();
        });
    }

    // Two regions become one and part again while one of them is behind. Neither circuit may notice.
    public static void redstoneStaysInStepWhenRegionsMergeAndSplit(GameTestHelper helper) {
        withOwnRegion(helper, 1280, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            int cells = index.regionizer().mergeRadius() + 2;
            ChunkPos other = new ChunkPos(
                chunk.x + cells * (1 << index.regionizer().sectionShift()) + 3, chunk.z);
            List<ChunkPos> around = around(chunk);
            List<ChunkPos> aroundOther = around(other);
            List<ChunkPos> bridge = IntStream.range(chunk.x + 2, other.x - 1)
                .mapToObj(x -> new ChunkPos(x, chunk.z)).toList();
            around.forEach(pos -> level.setChunkForced(pos.x, pos.z, true));
            aroundOther.forEach(pos -> forceTicking(level, pos));
            Circuit slow = new Circuit(level, chunk.getBlockAt(5, 110, 5));
            Circuit usual = new Circuit(level, other.getBlockAt(5, 110, 5));
            bridge.forEach(pos -> level.getChunk(pos.x, pos.z));
            AtomicInteger millis = new AtomicInteger();
            AtomicLong began = new AtomicLong();
            List<LoggingTicker> tickers = IntStream.range(0, 25).mapToObj(i ->
                (LoggingTicker) new LoggingTicker(i, posIn(chunk, i), new ArrayList<>()) {
                    @Override
                    public void tick() {
                        began.set(level.getGameTime());
                        work(millis.get());
                    }
                }).toList();
            Runnable fallBehind = () -> {
                millis.set(20);
                need(index, chunk);
                need(index, other);
                helper.assertTrue(stateAt(index, chunk).isUnfinished()
                    && level.getGameTime() - began.get() >= 4L, "the region is not behind");
            };
            int[] cycles = new int[1];
            Runnable twoMoreCycles = () -> {
                need(index, chunk);
                need(index, other);
                helper.assertTrue(!slow.cycles(cycles[0] + 2).isEmpty()
                    && !usual.cycles(cycles[0] + 2).isEmpty(), "the circuits are still running");
                cycles[0] = Math.min(slow.states.size(), usual.states.size()) / Circuit.CYCLE;
            };
            sequence.thenWaitUntil(() -> {
                around.forEach(pos -> assertTicking(helper, index, pos));
                aroundOther.forEach(pos -> assertTicking(helper, index, pos));
                helper.assertTrue(index.regionForChunk(chunk) != index.regionForChunk(other),
                    "the regions are one already");
            }).thenExecute(() -> {
                tickers.forEach(level::addBlockEntityTicker);
                slow.build();
                usual.build();
            }).thenWaitUntil(twoMoreCycles).thenWaitUntil(fallBehind).thenExecute(() ->
                bridge.forEach(pos -> level.setChunkForced(pos.x, pos.z, true))
            ).thenWaitUntil(() -> {
                need(index, chunk);
                helper.assertTrue(index.regionForChunk(chunk) == index.regionForChunk(other),
                    "the regions have not merged");
                millis.set(0);
            }).thenWaitUntil(twoMoreCycles).thenWaitUntil(fallBehind).thenExecute(() ->
                bridge.forEach(pos -> level.setChunkForced(pos.x, pos.z, false))
            ).thenWaitUntil(() -> {
                need(index, chunk);
                helper.assertTrue(index.regionForChunk(chunk) != index.regionForChunk(other),
                    "the regions have not split");
                millis.set(0);
            }).thenWaitUntil(twoMoreCycles).thenExecute(() -> {
                need(index, chunk);
                need(index, other);
                tickers.forEach(ticker -> ticker.removed = true);
                slow.removed = true;
                usual.removed = true;
                Stream.concat(around.stream(), aroundOther.stream()).forEach(
                    pos -> level.setChunkForced(pos.x, pos.z, false));
                release(level, chunk);
                assertRepeats(helper, "slow", slow);
                assertRepeats(helper, "usual", usual);
            }).thenSucceed();
        });
    }

    // A player presses a button while its region is far behind. Then something in the region does, at
    // the end of a tick that took it several server ticks.
    public static void aDelayCountsTheTicksOfItsRegion(GameTestHelper helper) {
        withOwnRegion(helper, 1536, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            int delay = 5;
            BlockPos button = chunk.getBlockAt(5, 110, 5);
            BlockState released = Blocks.STONE_BUTTON.defaultBlockState()
                .setValue(ButtonBlock.FACE, AttachFace.FLOOR);
            List<LoggingTicker> tickers = Stream.concat(
                slowTickers(chunk).stream(), slowTickers(chunk).stream()).toList();
            AtomicInteger rounds = new AtomicInteger();
            AtomicInteger pressedRounds = new AtomicInteger();
            Runnable press = () -> {
                level.setBlockAndUpdate(button, released.setValue(ButtonBlock.POWERED, true));
                level.scheduleTick(button, Blocks.STONE_BUTTON, delay);
            };
            BooleanSupplier pressed = () ->
                level.getBlockState(button).getValue(ButtonBlock.POWERED);
            AtomicInteger pressInRound = new AtomicInteger(-1);
            LoggingTicker counter = new LoggingTicker(0, button, new ArrayList<>(), 0) {
                @Override
                public void tick() {
                    if (pressed.getAsBoolean()) {
                        pressedRounds.incrementAndGet();
                    }
                    if (rounds.incrementAndGet() == pressInRound.get()) {
                        press.run();
                    }
                }
            };
            AtomicLong began = new AtomicLong();
            LoggingTicker first = new LoggingTicker(0, button, new ArrayList<>(), 0) {
                @Override
                public void tick() {
                    began.set(level.getGameTime());
                }
            };
            int[] pressedByPlayer = new int[1];
            List<Integer> saved = new ArrayList<>();
            sequence.thenExecute(() -> {
                level.setBlockAndUpdate(button.below(), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(button, released);
                level.addBlockEntityTicker(first);
                tickers.forEach(level::addBlockEntityTicker);
                level.addBlockEntityTicker(counter);
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(rounds.get() > 1 && stateAt(index, chunk).isUnfinished()
                    && level.getGameTime() - began.get() >= 4L, "the region is not behind");
            }).thenExecute(press).thenExecute(() -> {
                need(index, chunk);
                level.getBlockTicks().copyArea(new BoundingBox(button), new Vec3i(0, 10, 0));
                saved.addAll(savedDelays(level, chunk));
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(!pressed.getAsBoolean(), "the button is still pressed");
            }).thenExecute(() -> {
                pressedByPlayer[0] = pressedRounds.getAndSet(0);
                pressInRound.set(rounds.get() + 1);
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(rounds.get() > pressInRound.get() && !pressed.getAsBoolean(),
                    "the button is still pressed");
            }).thenExecute(() -> {
                need(index, chunk);
                tickers.forEach(ticker -> ticker.removed = true);
                first.removed = true;
                counter.removed = true;
                release(level, chunk);
                // One more if the region has yet to begin the tick it is counted from.
                helper.assertTrue(saved.equals(List.of(delay, delay))
                        || saved.equals(List.of(delay + 1, delay + 1)),
                    "the button and its copy were saved with delays of " + saved);
                // It is counted from the next tick on, and no more in the one that releases it.
                int byRegion = pressedRounds.get();
                helper.assertTrue(byRegion == delay - 1, "the region had the button pressed for "
                    + byRegion + " more ticks instead of " + (delay - 1));
                helper.assertTrue(
                    pressedByPlayer[0] >= delay - 1 && pressedByPlayer[0] <= delay + 1,
                    "the player had the button pressed for " + pressedByPlayer[0]
                        + " ticks of the region instead of " + delay);
            }).thenSucceed();
        });
    }

    private static void assertRepeats(GameTestHelper helper, String name, Circuit circuit) {
        int count = circuit.states.size() / Circuit.CYCLE;
        while (circuit.cycles(count).isEmpty()) {
            count--;
        }
        List<String> states = circuit.cycles(count);
        for (int i = Circuit.CYCLE; i < states.size(); i++) {
            String before = states.get(i - Circuit.CYCLE);
            helper.assertTrue(states.get(i).equals(before), "tick " + i + " of " + states.size()
                + " of the " + name + " circuit was " + states.get(i) + " instead of " + before);
        }
    }

    // A region that ticks only some of its block entities at a time. Repeaters and torches go on at
    // the usual pace, so a piston has to as well, or it lets go of its block.
    public static void pistonsStayInStepInAThrottledRegion(GameTestHelper helper) {
        withOwnRegion(helper, 1792, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            Circuit circuit = new Circuit(level, chunk.getBlockAt(5, 110, 5));
            List<LoggingTicker> tickers = slowTickers(chunk);
            boolean[] wasExtended = new boolean[1];
            int[] moves = new int[1];
            int[] throttled = new int[1];
            int[] dropped = new int[1];
            sequence.thenExecute(() -> {
                Config.adaptiveThrottling = true;
                tickers.forEach(level::addBlockEntityTicker);
                circuit.build();
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                throttled[0] += index.regionForChunk(chunk).tickDivisor() >= 3 ? 1 : 0;
                dropped[0] += circuit.holdsItsBlock() ? 0 : 1;
                if (circuit.extended() != wasExtended[0]) {
                    wasExtended[0] = !wasExtended[0];
                    moves[0]++;
                }
                helper.assertTrue(moves[0] >= 20, "the piston moved " + moves[0] + " times");
            }).thenExecute(() -> {
                need(index, chunk);
                tickers.forEach(ticker -> ticker.removed = true);
                circuit.removed = true;
                release(level, chunk);
                helper.assertTrue(throttled[0] > 40,
                    "the region was throttled in only " + throttled[0] + " ticks");
                helper.assertTrue(dropped[0] == 0,
                    "the piston was without its block in " + dropped[0] + " ticks");
            }).thenSucceed();
        });
    }

    private static final class CallbackBarrel extends BarrelBlockEntity {

        private final Runnable onTick;

        private CallbackBarrel(BlockPos pos, Runnable onTick) {
            super(pos, Blocks.BARREL.defaultBlockState());
            this.onTick = onTick;
        }

        @Override
        public void recheckOpen() {
            this.onTick.run();
        }

        // Runs the callback in every scheduled tick of the block.
        private static void place(ServerLevel level, BlockPos pos, Runnable onTick) {
            level.setBlock(pos, Blocks.BARREL.defaultBlockState(), 2);
            level.setBlockEntity(new CallbackBarrel(pos, onTick));
        }
    }

    public static void delaysAreAsInVanilla(GameTestHelper helper) {
        withOwnRegion(helper, 3072, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            BlockPos barrel = posIn(chunk, 0);
            BlockPos water = posIn(chunk, 1);
            AtomicLong scheduled = new AtomicLong();
            AtomicLong ran = new AtomicLong();
            AtomicLong fluidRan = new AtomicLong();
            LoggingTicker watch = new LoggingTicker(0, barrel, new ArrayList<>(), 0) {
                @Override
                public void tick() {
                    if (ran.get() != 0L && fluidRan.get() == 0L
                        && !level.getFluidTicks().hasScheduledTick(water, Fluids.WATER)) {
                        fluidRan.set(level.getGameTime());
                    }
                }
            };
            sequence.thenExecute(() -> {
                need(index, chunk);
                CallbackBarrel.place(level, barrel, () -> {
                    level.scheduleTick(water, Fluids.WATER, 5);
                    ran.set(level.getGameTime());
                });
                level.addBlockEntityTicker(watch);
                index.enqueueRegionWork(barrel, () -> {
                    scheduled.set(level.getGameTime());
                    level.scheduleTick(barrel, Blocks.BARREL, 5);
                });
            }).thenWaitUntil(() -> {
                need(index, chunk);
                helper.assertTrue(fluidRan.get() != 0L, "the fluid tick has not run");
            }).thenExecute(() -> {
                watch.removed = true;
                level.removeBlock(barrel, false);
                release(level, chunk);
                helper.assertTrue(ran.get() - scheduled.get() == 5L, "the block tick ran after "
                    + (ran.get() - scheduled.get()) + " ticks instead of 5");
                helper.assertTrue(fluidRan.get() - ran.get() == 5L, "the fluid tick ran after "
                    + (fluidRan.get() - ran.get()) + " ticks instead of 5");
            }).thenSucceed();
        });
    }

    // The first chunk of the next section to the east. It ticks blocks, but belongs to no region
    // until it is forced as well.
    private static ChunkPos edgeOf(ServerLevel level, LevelRegionIndex index, ChunkPos chunk) {
        int cell = 1 << index.regionizer().sectionShift();
        ChunkPos edge = new ChunkPos((Math.floorDiv(chunk.x, cell) + 1) * cell, chunk.z);
        for (int x = chunk.x + 1; x < edge.x; x++) {
            forceTicking(level, new ChunkPos(x, chunk.z));
        }
        return edge;
    }

    private static void unforceUpTo(ServerLevel level, ChunkPos chunk, ChunkPos edge) {
        for (int x = chunk.x + 1; x <= edge.x; x++) {
            level.setChunkForced(x, chunk.z, false);
        }
    }

    // The game time goes on when the overworld ticks. For all other dimensions, that is before their
    // own tick begins.
    public static void delaysLastWhileRegionsGrowAndShrink(GameTestHelper helper) {
        ServerLevel level = helper.getLevel().getServer().getLevel(Level.END);
        LevelRegionIndex index = RegionTracker.index(level);
        ChunkPos chunk = new ChunkPos(new ChunkPos(helper.absolutePos(BlockPos.ZERO)).x, 4096);
        forceTicking(level, chunk);
        ChunkPos edge = edgeOf(level, index, chunk);
        forceTicking(level, edge);
        BlockPos barrel = posIn(edge, 0);
        List<Long> due = new ArrayList<>();
        List<Long> ran = Collections.synchronizedList(new ArrayList<>());
        Runnable schedule = () -> {
            index.awaitAllRegions();
            due.add(level.getGameTime() + 20L);
            level.scheduleTick(barrel, Blocks.BARREL, 20);
        };
        helper.startSequence().thenWaitUntil(() -> {
            helper.assertTrue(index.regionForChunk(chunk) != null
                && index.regionForChunk(edge) != null, "the chunks have no region yet");
            CallbackBarrel.place(level, barrel, () -> ran.add(level.getGameTime()));
        }).thenExecute(schedule).thenExecuteFor(5, index::awaitAllRegions).thenExecute(() ->
            level.setChunkForced(edge.x, edge.z, false)
        ).thenWaitUntil(() -> {
            index.awaitAllRegions();
            helper.assertTrue(ran.size() == 1, "the first tick has not run");
            helper.assertTrue(index.regionForChunk(edge) == null, "the chunk is still in a region");
        }).thenExecute(schedule).thenExecuteFor(5, index::awaitAllRegions).thenExecute(() ->
            level.setChunkForced(edge.x, edge.z, true)
        ).thenWaitUntil(() -> {
            index.awaitAllRegions();
            helper.assertTrue(ran.size() == 2, "the second tick has not run");
            helper.assertTrue(index.regionForChunk(edge) != null, "the chunk is not in a region");
        }).thenExecute(() -> {
            index.awaitAllRegions();
            level.removeBlock(barrel, false);
            unforceUpTo(level, chunk, edge);
            level.setChunkForced(chunk.x, chunk.z, false);
            helper.assertTrue(ran.equals(due), "ticks due at " + due + " ran at " + ran);
        }).thenSucceed();
    }

    // A slow region that is at least four server ticks into its tick, for as long as it takes the
    // test to do something about it.
    private static void whenBehind(GameTestHelper helper, int chunksAway, BehindTest test) {
        withOwnRegion(helper, chunksAway, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            AtomicLong began = new AtomicLong();
            AtomicInteger rounds = new AtomicInteger();
            LoggingTicker first = new LoggingTicker(0, posIn(chunk, 0), new ArrayList<>(), 0) {
                @Override
                public void tick() {
                    began.set(level.getGameTime());
                    rounds.incrementAndGet();
                }
            };
            List<LoggingTicker> slow = Stream.concat(
                slowTickers(chunk).stream(), slowTickers(chunk).stream()).toList();
            sequence.thenExecute(() -> {
                level.addBlockEntityTicker(first);
                slow.forEach(level::addBlockEntityTicker);
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(rounds.get() > 1 && stateAt(index, chunk).isUnfinished()
                    && level.getGameTime() - began.get() >= 4L, "the region is not behind");
            });
            test.run(index, chunk, rounds, sequence, () -> {
                need(index, chunk);
                first.removed = true;
                slow.forEach(ticker -> ticker.removed = true);
                release(level, chunk);
            });
        });
    }

    private interface BehindTest {
        void run(LevelRegionIndex index, ChunkPos chunk, AtomicInteger rounds,
                 GameTestSequence sequence, Runnable end);
    }

    public static void aLoadedChunkKeepsItsDelays(GameTestHelper helper) {
        whenBehind(helper, 3328, (index, chunk, rounds, sequence, end) -> {
            ServerLevel level = helper.getLevel();
            BlockPos barrel = posIn(chunk, 40);
            int[] from = new int[1];
            AtomicInteger ranIn = new AtomicInteger();
            sequence.thenExecute(() -> {
                CallbackBarrel.place(level, barrel, () -> ranIn.set(rounds.get()));
                from[0] = rounds.get();
                LevelChunk loaded = level.getChunk(chunk.x, chunk.z);
                setSavedTicks(loaded, List.of(
                    new SavedTick<>(Blocks.BARREL, barrel, 5, TickPriority.NORMAL)));
                level.startTickingChunk(loaded);
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(ranIn.get() != 0, "the saved tick has not run");
            }).thenExecute(() -> {
                level.removeBlock(barrel, false);
                end.run();
                int waited = ranIn.get() - from[0];
                helper.assertTrue(waited == 4 || waited == 5,
                    "a saved tick with a delay of 5 ran after " + waited + " ticks of the region");
            }).thenSucceed();
        });
    }

    private static void setSavedTicks(LevelChunk chunk, List<SavedTick<Block>> saved) {
        try {
            var pending = LevelChunkTicks.class.getDeclaredField("pendingTicks");
            pending.setAccessible(true);
            pending.set(chunk.getBlockTicks(), saved);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }

    // Water that flows out of a slow region, say. The other side goes by the server's time.
    public static void aTickAcrossTheBorderKeepsItsDelay(GameTestHelper helper) {
        whenBehind(helper, 3584, (index, chunk, rounds, sequence, end) -> {
            ServerLevel level = helper.getLevel();
            ChunkPos edge = edgeOf(level, index, chunk);
            BlockPos barrel = posIn(edge, 0);
            AtomicInteger scheduled = new AtomicInteger();
            AtomicInteger ran = new AtomicInteger();
            AtomicBoolean inBlockTicks = new AtomicBoolean();
            // Late in the region's tick.
            LoggingTicker last = new LoggingTicker(0, posIn(chunk, 60), new ArrayList<>(), 0) {
                @Override
                public void tick() {
                    if (scheduled.get() == 0) {
                        scheduled.set(level.getServer().getTickCount());
                        level.scheduleTick(barrel, Blocks.BARREL, 5);
                    }
                }
            };
            sequence.thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(level.isPositionEntityTicking(new ChunkPos(edge.x - 1, edge.z)
                    .getMiddleBlockPosition(0)), "the chunks beside it do not tick yet");
            }).thenExecute(() -> {
                CallbackBarrel.place(level, barrel, () -> {
                    ran.set(level.getServer().getTickCount());
                    inBlockTicks.set(level.isHandlingTick());
                });
                level.addBlockEntityTicker(last);
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(ran.get() != 0, "the tick has not run");
            }).thenExecute(() -> {
                last.removed = true;
                level.removeBlock(barrel, false);
                unforceUpTo(level, chunk, edge);
                end.run();
                int waited = ran.get() - scheduled.get();
                helper.assertTrue(waited >= 5 && waited <= 7,
                    "a tick with a delay of 5 ran after " + waited + " server ticks");
                helper.assertTrue(inBlockTicks.get(), "pistons there cannot tell their phase");
            }).thenSucceed();
        });
    }

    // The main thread ticks it from then on.
    public static void aBlockEntityLeavesWithItsChunk(GameTestHelper helper) {
        withOwnRegion(helper, 3840, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            ChunkPos edge = edgeOf(level, index, chunk);
            forceTicking(level, edge);
            List<LoggingTicker> slow = slowTickers(chunk);
            AtomicInteger inRegion = new AtomicInteger();
            AtomicInteger outside = new AtomicInteger();
            AtomicReference<String> strayed = new AtomicReference<>();
            LoggingTicker leaving = new LoggingTicker(0, posIn(edge, 0), new ArrayList<>(), 0) {
                @Override
                public void tick() {
                    Region region = RegionThreadContext.current();
                    (region == null ? outside : inRegion).incrementAndGet();
                    if (region != null && !region.ownsChunk(edge.x, edge.z)) {
                        strayed.set("ticked by " + region);
                    }
                }
            };
            int[] seen = new int[1];
            sequence.thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(index.regionForChunk(edge) != null
                    && index.regionForChunk(edge) == index.regionForChunk(chunk), "not one region");
            }).thenExecute(() -> {
                slow.forEach(level::addBlockEntityTicker);
                level.addBlockEntityTicker(leaving);
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                boolean justTicked = inRegion.get() > seen[0];
                seen[0] = inRegion.get();
                // The next one is still to come in the pass that has begun.
                helper.assertTrue(seen[0] > 1 && !justTicked
                    && stateAt(index, chunk).isUnfinished(), "not in the middle of a pass");
                level.setChunkForced(edge.x, edge.z, false);
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(outside.get() >= 10, "the main thread does not tick it");
            }).thenExecute(() -> {
                need(index, chunk);
                leaving.removed = true;
                slow.forEach(ticker -> ticker.removed = true);
                unforceUpTo(level, chunk, edge);
                release(level, chunk);
                helper.assertTrue(strayed.get() == null,
                    "a block entity outside the region was " + strayed.get());
            }).thenSucceed();
        });
    }

    public static void dueTicksWaitUntilTheirChunkTicksAgain(GameTestHelper helper) {
        whenAChunkStopsTicking(helper, 4992, (level, index, chunk) -> {
            ChunkPos edge = edgeOf(level, index, chunk);
            return new ChunkPos(edge.x + 1, edge.z);
        });
    }

    // Regions are made of whole sections, so the edge of one can hold chunks that do not tick.
    public static void dueTicksWaitInAChunkThatStaysInItsRegion(GameTestHelper helper) {
        whenAChunkStopsTicking(helper, 6016, SlowRegionGameTestCases::farInTheSection);
    }

    private interface FarChunk {
        ChunkPos of(ServerLevel level, LevelRegionIndex index, ChunkPos chunk);
    }

    // In the same section, but two chunks away, where a chunk that ticks does not reach. Sections
    // may be too small for that.
    private static ChunkPos farInTheSection(ServerLevel level, LevelRegionIndex index,
                                            ChunkPos chunk) {
        int cell = 1 << index.regionizer().sectionShift();
        int first = Math.floorDiv(chunk.x, cell) * cell;
        return new ChunkPos(chunk.x - first >= 2 ? chunk.x - 2 : chunk.x + 2, chunk.z);
    }

    private static List<ChunkPos> forceUpTo(ServerLevel level, ChunkPos chunk, ChunkPos far) {
        List<ChunkPos> forced = new ArrayList<>();
        int step = Integer.signum(far.x - chunk.x);
        for (int x = chunk.x + step; x != far.x + step; x += step) {
            forced.add(new ChunkPos(x, chunk.z));
        }
        forced.forEach(pos -> forceTicking(level, pos));
        return forced;
    }

    // The chunk stops while its region is in the middle of the ticks that are due there. As in
    // vanilla they wait in the chunk, also if there is a later one for the same block.
    private static void whenAChunkStopsTicking(GameTestHelper helper, int chunksAway,
                                               FarChunk farChunk) {
        withOwnRegion(helper, chunksAway, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            ChunkPos far = farChunk.of(level, index, chunk);
            List<ChunkPos> forced = forceUpTo(level, chunk, far);
            BlockPos last = posIn(far, 0);
            AtomicInteger slowOnes = new AtomicInteger();
            List<Boolean> ran = Collections.synchronizedList(new ArrayList<>());
            sequence.thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(index.regionForChunk(far) != null
                    && index.regionForChunk(far) == index.regionForChunk(chunk), "not one region");
                helper.assertTrue(level.getChunkSource().isPositionTicking(far.toLong()),
                    "the chunk does not tick yet");
            }).thenExecute(() -> {
                CallbackBarrel.place(level, last,
                    () -> ran.add(level.getChunkSource().isPositionTicking(far.toLong())));
                scheduleSlowTicks(level, chunk, slowOnes, last);
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(slowOnes.get() > 0, "no tick has run");
            }).thenExecute(() -> {
                helper.assertTrue(level.getBlockTicks().willTickThisTick(last, Blocks.BARREL),
                    "the last tick is not due");
                level.scheduleTick(last, Blocks.BARREL, 1);
                forced.stream().skip(Math.max(0, forced.size() - 2))
                    .forEach(pos -> level.setChunkForced(pos.x, pos.z, false));
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(!level.getChunkSource().isPositionTicking(far.toLong())
                    && slowOnes.get() == UNITS, "the chunk still ticks");
            }).thenExecuteFor(5, () -> needInTime(index, chunk)).thenExecute(() ->
                level.setChunkForced(far.x, far.z, true)
            ).thenWaitUntil(() ->
                helper.assertTrue(!ran.isEmpty(), "the last tick has not run")
            ).thenExecuteFor(5, () -> needInTime(index, chunk)).thenExecute(() -> {
                need(index, chunk);
                removeSlowTicks(level, chunk);
                level.removeBlock(last, false);
                forced.forEach(pos -> level.setChunkForced(pos.x, pos.z, false));
                release(level, chunk);
                helper.assertTrue(ran.equals(List.of(true, true)),
                    "the two last ticks ran in a chunk that ticks: " + ran);
            }).thenSucceed();
        });
    }

    // Slow ones, and then those of other barrels. All are due in the same tick, which takes the
    // region several server ticks.
    private static void scheduleSlowTicks(ServerLevel level, ChunkPos chunk, AtomicInteger done,
                                          BlockPos... others) {
        for (int i = 0; i < UNITS; i++) {
            CallbackBarrel.place(level, posIn(chunk, i), () -> {
                work();
                done.incrementAndGet();
            });
        }
        RegionTracker.index(level).enqueueRegionWork(posIn(chunk, 0), () -> {
            for (int i = 0; i < UNITS; i++) {
                level.scheduleTick(posIn(chunk, i), Blocks.BARREL, 2);
            }
            for (BlockPos other : others) {
                level.scheduleTick(other, Blocks.BARREL, 2);
            }
        });
    }

    private static void removeSlowTicks(ServerLevel level, ChunkPos chunk) {
        for (int i = 0; i < UNITS; i++) {
            level.removeBlock(posIn(chunk, i), false);
        }
    }

    // As when a machine looks at its other end, and only its own end is force-loaded.
    public static void aWorkerGetsAChunkThatIsNotLoaded(GameTestHelper helper) {
        withOwnRegion(helper, 6528, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            long misses = RegionTracker.unavailableChunks();
            BlockPos machine = posIn(chunk, 0);
            List<BlockPos> ends = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                ends.add(machine.offset((8 + 2 * i) * 16, 0, 0));
            }
            AtomicInteger written = new AtomicInteger();
            AtomicReference<String> problem = new AtomicReference<>();
            sequence.thenExecute(() -> {
                CallbackBarrel.place(level, machine,
                    () -> placeInUnloadedChunks(level, ends, written, problem));
                level.scheduleTick(machine, Blocks.BARREL, 2);
            }).thenWaitUntil(() -> helper.assertTrue(
                written.get() == ends.size() || problem.get() != null
                    || !RegionTracker.parallelAllowed(), "the tick has not run")
            ).thenExecute(() -> {
                need(index, chunk);
                ends.forEach(end -> helper.assertTrue(level.getBlockState(end).is(Blocks.STONE),
                    "the block at " + end + " is lost"));
                ends.forEach(end -> level.removeBlock(end, false));
                level.removeBlock(machine, false);
                release(level, chunk);
                helper.assertTrue(problem.get() == null, String.valueOf(problem.get()));
                helper.assertTrue(RegionTracker.parallelAllowed()
                        && RegionTracker.unavailableChunks() == misses,
                    "the server fell back: " + RegionTracker.degradeReason());
            }).thenSucceed();
        });
    }

    private static void placeInUnloadedChunks(ServerLevel level, List<BlockPos> ends,
                                              AtomicInteger written,
                                              AtomicReference<String> problem) {
        if (!RegionWorkers.isWorkerThread()) {
            problem.set("the tick ran on " + Thread.currentThread().getName());
        }
        for (BlockPos end : ends) {
            if (level.hasChunkAt(end)) {
                problem.set("the chunk of " + end + " was loaded already");
            }
            level.getBlockState(end);
            level.setBlock(end, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
            if (level.getBlockState(end).is(Blocks.STONE)) {
                written.incrementAndGet();
            }
        }
    }

    // Observers and the like ask this of whatever changes beside them.
    public static void aWorkerAsksForTheScheduledTicksOfAnotherRegion(GameTestHelper helper) {
        withOwnRegion(helper, 6784, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            BlockPos away = posIn(chunk, 0).offset(8 * 16, 0, 0);
            AtomicReference<String> answer = new AtomicReference<>();
            sequence.thenExecute(() -> {
                level.getChunkAt(away);
                level.scheduleTick(away, Blocks.BARREL, 10_000);
                index.enqueueRegionWork(posIn(chunk, 0), () -> answer.set(
                    RegionWorkers.isWorkerThread() + " "
                        + level.getBlockTicks().hasScheduledTick(away, Blocks.BARREL) + " "
                        + level.getBlockTicks().hasScheduledTick(away, Blocks.STONE) + " "
                        + (level.getBlockTicks().count() > 0)));
            }).thenWaitUntil(() -> helper.assertTrue(answer.get() != null, "not asked yet")
            ).thenExecute(() -> {
                level.getBlockTicks().clearArea(BoundingBox.fromCorners(away, away));
                release(level, chunk);
                helper.assertTrue(answer.get().equals("true true false true"),
                    "on a worker, scheduled, not scheduled, any: " + answer.get());
                helper.assertTrue(RegionTracker.parallelAllowed(),
                    "the server fell back: " + RegionTracker.degradeReason());
            }).thenSucceed();
        });
    }

    // Moves between two chunk sections again and again in its tick, and lets another region see it.
    private static final class RestlessStand extends ArmorStand {

        private final double homeX;
        private final Runnable onTick;

        private RestlessStand(ServerLevel level, BlockPos pos, Runnable onTick) {
            super(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            this.homeX = this.getX();
            this.onTick = onTick;
            this.setNoGravity(true);
        }

        @Override
        public void tick() {
            for (int i = 1; i <= 20; i++) {
                this.setPos(this.homeX + 16.0 * (i % 2), this.getY(), this.getZ());
            }
            this.onTick.run();
        }
    }

    private interface TwoRegionTest {
        void run(ChunkPos chunk, ChunkPos other, List<RestlessStand> stands,
                 GameTestSequence sequence);
    }

    private static final int STANDS = 40;

    // The other region is busy with entities that move all the time.
    private static void besideABusyRegion(GameTestHelper helper, int chunksAway, Runnable onTick,
                                          TwoRegionTest test) {
        withOwnRegion(helper, chunksAway, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            ChunkPos other = new ChunkPos(chunk.x + 40, chunk.z);
            forceTicking(level, other);
            List<RestlessStand> stands = new ArrayList<>();
            test.run(chunk, other, stands, sequence.thenWaitUntil(() -> {
                assertTicking(helper, index, other);
                helper.assertTrue(stateAt(index, chunk) != stateAt(index, other), "one region");
            }).thenExecute(() -> {
                for (int i = 0; i < STANDS; i++) {
                    RestlessStand stand = new RestlessStand(level, posIn(other, i), onTick);
                    stands.add(stand);
                    level.addFreshEntity(stand);
                }
            }).thenWaitUntil(() -> helper.assertTrue(
                stands.stream().allMatch(stand -> level.getEntity(stand.getId()) == stand),
                "not all there yet")));
        });
    }

    // Between regions nothing ticks, but the workers of both can look there at once. A search makes
    // the section keep a list of what was looked for, and mods such as Lithium add lists of theirs.
    public static void aWorkerSearchesCopiesBetweenRegions(GameTestHelper helper) {
        withOwnRegion(helper, 7552, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            int cell = 1 << index.regionizer().sectionShift();
            BlockPos beside = posIn(new ChunkPos(chunk.x - cell, chunk.z), 0);
            BlockPos between = posIn(new ChunkPos(chunk.x - 2 * cell, chunk.z), 0);
            List<ArmorStand> stands = new ArrayList<>();
            AtomicReference<String> seen = new AtomicReference<>();
            sequence.thenExecute(() -> {
                for (BlockPos pos : List.of(beside, between)) {
                    ChunkPos at = new ChunkPos(pos);
                    level.getChunkSource().addRegionTicket(TicketType.PORTAL, at, 0, pos);
                    level.getChunk(at.x, at.z);
                    ArmorStand stand = new ArmorStand(level, pos.getX(), pos.getY(), pos.getZ());
                    stand.setNoGravity(true);
                    stands.add(stand);
                    level.addFreshEntity(stand);
                }
            }).thenExecuteAfter(2, () -> index.enqueueRegionWork(posIn(chunk, 0), () ->
                seen.set(RegionWorkers.isWorkerThread() + " "
                    + ownSection(level, beside, beside) + " " + ownSection(level, between, between)
                    + " " + ownSection(level, between, beside)))
            ).thenWaitUntil(() -> helper.assertTrue(seen.get() != null, "not searched yet")
            ).thenExecute(() -> {
                stands.forEach(Entity::discard);
                release(level, chunk);
                helper.assertTrue(seen.get().equals("true [true] [false] [false, true]"),
                    "on a worker, sections beside and between that are the level's: " + seen.get());
            }).thenSucceed();
        });
    }

    // For each section that a search there finds, whether it is the one of the level.
    private static List<Boolean> ownSection(ServerLevel level, BlockPos from, BlockPos to) {
        List<Boolean> found = new ArrayList<>();
        searchSections(EntityStorageBinding.shardedStorageOf(level),
            AABB.encapsulatingFullBlocks(from, to), found);
        return found;
    }

    private static <T extends EntityAccess> void searchSections(
            RegionShardedEntityStorage<T> storage, AABB box, List<Boolean> found) {
        storage.forEachAccessibleNonEmptySection(box, section -> {
            EntityAccess first = section.getEntities().findFirst().orElseThrow();
            found.add(section == storage.getSection(SectionPos.asLong(first.blockPosition())));
            return AbortableIterationConsumer.Continuation.CONTINUE;
        });
    }

    // As for something that a moving structure takes along over a great distance.
    public static void aWorkerFindsEntitiesInAnotherRegion(GameTestHelper helper) {
        List<Integer> found = Collections.synchronizedList(new ArrayList<>());
        besideABusyRegion(helper, 7040, () -> work(1), (chunk, other, stands, sequence) -> {
            ServerLevel level = helper.getLevel();
            LevelRegionIndex index = RegionTracker.index(level);
            AABB between = AABB.encapsulatingFullBlocks(posIn(chunk, 0), posIn(other, 0))
                .inflate(40.0);
            for (int round = 0; round < 20; round++) {
                sequence.thenExecuteAfter(1, () -> index.enqueueRegionWork(posIn(chunk, 0), () -> {
                    if (RegionWorkers.isWorkerThread()) {
                        for (int i = 0; i < 3; i++) {
                            found.add(level.getEntitiesOfClass(RestlessStand.class, between).size());
                            work(1);
                        }
                    }
                }));
            }
            sequence.thenWaitUntil(() -> helper.assertTrue(found.size() == 60,
                "searches: " + found.size())
            ).thenExecute(() -> {
                stands.forEach(Entity::discard);
                release(level, chunk, other);
                helper.assertTrue(found.stream().allMatch(count -> count == STANDS),
                    "found " + found + " of " + STANDS);
                helper.assertTrue(RegionTracker.parallelAllowed(),
                    "the server fell back: " + RegionTracker.degradeReason());
            }).thenSucceed();
        });
    }

    public static void aWorkerMovesAnEntityIntoAnotherRegion(GameTestHelper helper) {
        List<Integer> found = Collections.synchronizedList(new ArrayList<>());
        AtomicReference<AABB> around = new AtomicReference<>();
        ServerLevel level = helper.getLevel();
        // The busy region looks at its own entities, among which others come and go.
        Runnable look = () -> {
            work(1);
            found.add(level.getEntitiesOfClass(RestlessStand.class, around.get()).size());
        };
        besideABusyRegion(helper, 7168, look, (chunk, other, stands, sequence) -> {
            LevelRegionIndex index = RegionTracker.index(level);
            BlockPos here = posIn(chunk, 0);
            BlockPos there = posIn(other, 0);
            around.set(new AABB(there).inflate(40.0));
            List<ArmorStand> travellers = new ArrayList<>();
            AtomicInteger trips = new AtomicInteger();
            sequence.thenExecute(() -> {
                for (int i = 0; i < 20; i++) {
                    ArmorStand stand = new ArmorStand(level, here.getX(), here.getY(), here.getZ());
                    stand.setNoGravity(true);
                    travellers.add(stand);
                    level.addFreshEntity(stand);
                }
                index.enqueueRegionWork(here, () -> {
                    for (ArmorStand stand : travellers) {
                        stand.setPos(there.getX(), there.getY(), there.getZ());
                        stand.setPos(here.getX(), here.getY(), here.getZ());
                        stand.setPos(there.getX(), there.getY(), there.getZ());
                        trips.incrementAndGet();
                    }
                    travellers.get(0).discard();
                });
            }).thenWaitUntil(() -> helper.assertTrue(trips.get() == 20 && found.size() > STANDS
                && travellers.get(0).isRemoved()
                && travellers.stream().skip(1).allMatch(stateAt(index, other)::containsEntity),
                "trips: " + trips.get())
            ).thenExecute(() -> {
                List<ArmorStand> arrived = level.getEntitiesOfClass(ArmorStand.class, around.get(),
                    travellers::contains);
                boolean stayed = travellers.stream().anyMatch(stateAt(index, chunk)::containsEntity);
                travellers.forEach(Entity::discard);
                stands.forEach(Entity::discard);
                release(level, chunk, other);
                helper.assertTrue(arrived.size() == 19, "arrived: " + arrived.size());
                helper.assertTrue(!stayed, "still in the region it came from");
                helper.assertTrue(found.stream().allMatch(count -> count == STANDS),
                    "found " + found + " of " + STANDS);
                helper.assertTrue(RegionTracker.parallelAllowed(),
                    "the server fell back: " + RegionTracker.degradeReason());
            }).thenSucceed();
        });
    }

    // A chunk stays in memory for a while after nothing needs it, and beside a region even for good.
    public static void aWorkerLoadsAChunkThatIsOnlyInMemory(GameTestHelper helper) {
        withOwnRegion(helper, 7424, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            BlockPos beside = posIn(chunk, 0).offset(4 * 16, 0, 0);
            AtomicReference<String> answer = new AtomicReference<>();
            sequence.thenExecute(() -> level.getChunkAt(beside)
            ).thenWaitUntil(() -> helper.assertTrue(level.getChunkSource().getChunkNow(
                beside.getX() >> 4, beside.getZ() >> 4) == null, "still loaded")
            ).thenExecute(() -> index.enqueueRegionWork(posIn(chunk, 0), () -> {
                boolean before = level.hasChunkAt(beside);
                level.getBlockState(beside);
                answer.set(RegionWorkers.isWorkerThread() + " " + before + " "
                    + level.hasChunkAt(beside));
            })).thenWaitUntil(() -> helper.assertTrue(answer.get() != null, "not asked yet")
            ).thenExecute(() -> {
                release(level, chunk);
                helper.assertTrue(answer.get().equals("true false true"),
                    "on a worker, loaded before, loaded after: " + answer.get());
                helper.assertTrue(RegionTracker.parallelAllowed(),
                    "the server fell back: " + RegionTracker.degradeReason());
            }).thenSucceed();
        });
    }

    private static void workUntil(int most, BooleanSupplier done) {
        for (int i = 0; i < most && !done.getAsBoolean(); i++) {
            work(1);
        }
    }

    // The entity is gone by the time the main thread gets to its move.
    public static void anEntityRemovedWhileItMovesStaysGone(GameTestHelper helper) {
        withOwnRegion(helper, 7296, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            BlockPos here = posIn(chunk, 0);
            BlockPos there = here.offset(40 * 16, 0, 0);
            ArmorStand stand = new ArmorStand(level, here.getX(), here.getY(), here.getZ());
            stand.setNoGravity(true);
            AtomicReference<String> step = new AtomicReference<>("none");
            AtomicBoolean moved = new AtomicBoolean();
            // The main thread may need the region before it gets to this test, so the region offers
            // to move for a moment only, and does so again in a later tick.
            Runnable offer = () -> {
                step.set("offered");
                workUntil(20, () -> !step.get().equals("offered"));
                if (!step.compareAndSet("offered", "none")) {
                    stand.setPos(there.getX(), there.getY(), there.getZ());
                    moved.set(true);
                }
            };
            sequence.thenExecute(() -> {
                forceTicking(level, new ChunkPos(there));
                level.addFreshEntity(stand);
            }).thenWaitUntil(() -> {
                if (step.compareAndSet("none", "queued")) {
                    index.enqueueRegionWork(here, offer);
                }
                workUntil(20, () -> step.get().equals("offered"));
                helper.assertTrue(step.compareAndSet("offered", "accepted"), "not begun yet");
            }).thenExecute(() -> {
                // As in the middle of the chunk system.
                boolean held = MainThreadCalls.hold();
                try {
                    workUntil(5000, MainThreadCalls::keepsRegionsWaiting);
                    helper.assertTrue(MainThreadCalls.keepsRegionsWaiting(), "it does not ask");
                    stand.discard();
                } finally {
                    MainThreadCalls.release(held);
                }
            }).thenWaitUntil(() -> helper.assertTrue(moved.get(), "not moved yet")
            ).thenExecute(() -> {
                int ghosts = level.getEntitiesOfClass(ArmorStand.class,
                    AABB.encapsulatingFullBlocks(here, there).inflate(4.0)).size();
                release(level, chunk, new ChunkPos(there));
                helper.assertTrue(ghosts == 0, "still found: " + ghosts);
                helper.assertTrue(RegionTracker.parallelAllowed(),
                    "the server fell back: " + RegionTracker.degradeReason());
            }).thenSucceed();
        });
    }

    // The region is in the middle of its tick for a while and waits for chunks again and again.
    // What it does at the end of the tick must be in what is saved.
    public static void aChunkIsNotUnloadedInTheMiddleOfItsTick(GameTestHelper helper) {
        withOwnRegion(helper, 6912, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            BlockPos chest = posIn(chunk, 0);
            ArmorStand stand = new ArmorStand(level, chest.getX() + 0.5, chest.getY() + 1.0,
                chest.getZ() + 0.5);
            stand.setNoGravity(true);
            AtomicInteger steps = new AtomicInteger();
            AtomicBoolean gone = new AtomicBoolean();
            sequence.thenExecute(() -> {
                level.setBlock(chest, Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
                level.addFreshEntity(stand);
                ChestBlockEntity blockEntity = (ChestBlockEntity) level.getBlockEntity(chest);
                index.enqueueRegionWork(chest, () -> {
                    LevelChunk own = level.getChunkAt(chest);
                    for (int i = 0; i < 60; i++) {
                        work(5);
                        level.getBlockState(chest.offset((40 + i) * 16, 0, 0));
                        steps.incrementAndGet();
                    }
                    // As after an autosave: what follows has to mark the chunk again.
                    own.setUnsaved(false);
                    blockEntity.setItem(0, new ItemStack(Items.DIAMOND));
                    stand.addTag("ticked");
                });
            }).thenWaitUntil(() -> helper.assertTrue(steps.get() > 0, "the tick has not begun")
            ).thenExecute(() -> {
                release(level, chunk);
                // The chunk stops ticking and would be unloaded, all in one step.
                level.getChunkSource().tick(() -> true, false);
                ((ServerLevelEntityManagerAccessor) level).tessellate$getEntityManager().tick();
            }).thenWaitUntil(() -> {
                boolean loaded = level.getChunkSource().getChunkNow(chunk.x, chunk.z) != null;
                gone.compareAndSet(false, !loaded && stand.isRemoved());
                helper.assertTrue(gone.get(), "the chunk is still loaded");
            }).thenExecute(() -> {
                helper.assertTrue(steps.get() == 60, "unloaded after step " + steps.get());
                level.setChunkForced(chunk.x, chunk.z, true);
            }).thenWaitUntil(() -> helper.assertTrue(level.getEntity(stand.getUUID()) != null,
                "the entity is not back")
            ).thenExecute(() -> {
                boolean item = level.getBlockEntity(chest) instanceof ChestBlockEntity again
                    && again.getItem(0).is(Items.DIAMOND);
                Entity again = level.getEntity(stand.getUUID());
                boolean tag = again.getTags().contains("ticked");
                again.discard();
                level.removeBlock(chest, false);
                level.setChunkForced(chunk.x, chunk.z, false);
                helper.assertTrue(item && tag, "saved in the middle of the tick: the chest "
                    + (item ? "kept" : "lost") + " and the entity " + (tag ? "kept" : "lost")
                    + " what the end of it did");
                helper.assertTrue(RegionTracker.parallelAllowed(),
                    "the server fell back: " + RegionTracker.degradeReason());
            }).thenSucceed();
        });
    }

    // As aWorkerGetsAChunkThatIsNotLoaded, without regions that run on their own: the main thread waits for all of them.
    public static void aBarrierWorkerGetsAChunkThatIsNotLoaded(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long misses = RegionTracker.unavailableChunks();
        BlockPos start = helper.absolutePos(BlockPos.ZERO).offset(0, 0, 6656 * 16);
        AtomicInteger read = new AtomicInteger();
        List<Runnable> tasks = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            BlockPos first = start.offset(i * 160, 0, 0);
            tasks.add(() -> {
                for (int next = 0; next < 3; next++) {
                    level.getBlockState(first.offset(0, 0, next * 160));
                    read.incrementAndGet();
                }
            });
        }
        RegionWorkers.runAllAndWait(tasks);
        helper.assertTrue(read.get() == 9 && RegionTracker.parallelAllowed()
                && RegionTracker.unavailableChunks() == misses,
            "the server fell back: " + RegionTracker.degradeReason());
        helper.succeed();
    }

    // Some mods save a chunk only after it has left the level.
    public static void anUnloadedChunkKeepsItsDelays(GameTestHelper helper) {
        withOwnRegion(helper, 5504, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            AtomicInteger slowOnes = new AtomicInteger();
            BlockPos later = posIn(chunk, UNITS);
            int[] serverTicks = new int[1];
            sequence.thenExecute(() -> {
                scheduleSlowTicks(level, chunk, slowOnes);
                CallbackBarrel.place(level, later, () -> { });
                level.scheduleTick(later, Blocks.BARREL, 60);
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(slowOnes.get() > 0 && ++serverTicks[0] >= 5, "not behind");
            }).thenExecute(() -> {
                helper.assertTrue(slowOnes.get() < UNITS - 1, "the ticks have all run");
                LevelChunk loaded = level.getChunk(chunk.x, chunk.z);
                List<Integer> before = savedDelays(level, chunk).stream().sorted().toList();
                loaded.unregisterTickContainerFromLevel(level);
                List<Integer> after = savedDelays(level, chunk).stream().sorted().toList();
                loaded.registerTickContainerInLevel(level);
                removeSlowTicks(level, chunk);
                level.removeBlock(later, false);
                release(level, chunk);
                helper.assertTrue(after.equals(before), "a chunk with the delays " + before
                    + " had the delays " + after + " once it had left the level");
            }).thenSucceed();
        });
    }

    // Two halves of a region part in the middle of the ticks that are due. Those that have run and
    // those still to run began at the same time, in both halves.
    public static void dueTicksKeepTheirTimeWhenRegionsSplit(GameTestHelper helper) {
        withOwnRegion(helper, 5632, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            int cell = 1 << index.regionizer().sectionShift();
            ChunkPos bridge = new ChunkPos(chunk.x + cell, chunk.z);
            ChunkPos other = new ChunkPos(
                chunk.x + (index.regionizer().mergeRadius() + 1) * cell, chunk.z);
            forceTicking(level, bridge);
            forceTicking(level, other);
            AtomicInteger slowOnes = new AtomicInteger();
            DelayWatch here = new DelayWatch(level, posIn(chunk, UNITS));
            DelayWatch there = new DelayWatch(level, posIn(other, 0));
            sequence.thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(index.regionForChunk(other) != null
                    && index.regionForChunk(other) == index.regionForChunk(chunk), "not one region");
                assertTicking(helper, index, other);
            }).thenExecute(() -> {
                need(index, chunk);
                here.place();
                there.place();
                scheduleSlowTicks(level, chunk, slowOnes, here.pos, there.pos);
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(slowOnes.get() > 0, "no tick has run");
            }).thenExecute(() ->
                level.setChunkForced(bridge.x, bridge.z, false)
            ).thenWaitUntil(() -> {
                needInTime(index, chunk);
                needInTime(index, other);
                helper.assertTrue(here.ran == 2 && there.ran == 2, "the last ticks have not run");
            }).thenExecute(() -> {
                need(index, chunk);
                need(index, other);
                here.remove();
                there.remove();
                removeSlowTicks(level, chunk);
                release(level, chunk, other);
                helper.assertTrue(here.region != there.region, "they ran before the regions split");
                helper.assertTrue(here.rounds == there.rounds, "the same delays took "
                    + here.rounds + " ticks of one region and " + there.rounds + " of the other");
            }).thenSucceed();
        });
    }

    // Counts the ticks of its region that a delay and then another one take.
    private static final class DelayWatch extends LoggingTicker {

        private final ServerLevel level;
        private final BlockPos pos;
        private int ticks;
        private volatile int rounds;
        private volatile int ran;
        private volatile Region region;

        private DelayWatch(ServerLevel level, BlockPos pos) {
            super(0, pos, new ArrayList<>(), 0);
            this.level = level;
            this.pos = pos;
        }

        private void place() {
            CallbackBarrel.place(this.level, this.pos, this::ranNow);
            this.level.addBlockEntityTicker(this);
        }

        private void ranNow() {
            this.ran++;
            if (this.ran == 1) {
                this.region = RegionThreadContext.current();
                this.level.scheduleTick(this.pos, Blocks.BARREL, 5);
            } else {
                this.rounds = this.ticks;
            }
        }

        // Comes after the scheduled ticks in every tick of the region.
        @Override
        public void tick() {
            this.ticks++;
        }

        private void remove() {
            this.removed = true;
            this.level.removeBlock(this.pos, false);
        }
    }

    // No command does this, but mods can.
    public static void ticksGoOnWhenTheTimeIsSetBack(GameTestHelper helper) {
        withOwnRegion(helper, 5760, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            ServerLevelData time = (ServerLevelData) level.getLevelData();
            AtomicInteger slowOnes = new AtomicInteger();
            AtomicInteger clockTicks = new AtomicInteger();
            AtomicInteger waterTicks = new AtomicInteger();
            BlockPos clock = posIn(chunk, UNITS);
            BlockPos water = posIn(chunk, UNITS + 1);
            // A game test stands still at times before its start.
            sequence.thenIdle(SET_BACK + 20).thenExecute(() -> {
                CallbackBarrel.place(level, clock, () -> {
                    clockTicks.incrementAndGet();
                    level.scheduleTick(clock, Blocks.BARREL, 2);
                    if (!level.getFluidTicks().hasScheduledTick(water, Fluids.WATER)) {
                        waterTicks.incrementAndGet();
                        level.scheduleTick(water, Fluids.WATER, 2);
                    }
                });
                scheduleSlowTicks(level, chunk, slowOnes, clock);
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(slowOnes.get() > 0, "no tick has run");
            }).thenExecute(() -> {
                helper.assertTrue(slowOnes.get() < UNITS - 1, "the ticks have all run");
                time.setGameTime(time.getGameTime() - SET_BACK);
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(slowOnes.get() == UNITS, "not all ticks have run");
            }).thenExecuteFor(40, () -> needInTime(index, chunk)).thenExecute(() -> {
                need(index, chunk);
                time.setGameTime(time.getGameTime() + SET_BACK);
                removeSlowTicks(level, chunk);
                level.removeBlock(clock, false);
                release(level, chunk);
                helper.assertTrue(clockTicks.get() >= 10 && waterTicks.get() >= 5,
                    "after the game time was set back, a clock ticked " + clockTicks.get()
                        + " times and water " + waterTicks.get() + " times in 40 server ticks");
            }).thenSucceed();
        });
    }

    // The region has no time for more than one block event per turn.
    public static void blockEventsThatHaveToWaitHoldNothingUp(GameTestHelper helper,
            BiFunction<ServerLevel, String, ServerPlayer> playerFactory) {
        withOwnRegion(helper, 5888, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            ChunkPos far = farInTheSection(level, index, chunk);
            BlockPos barrel = posIn(chunk, 1);
            SlowStand ride = SlowStand.create(level, posIn(chunk, 0));
            ServerPlayer player = playerFactory.apply(level, "waiting-events");
            player.setNoGravity(true);
            AtomicInteger rounds = new AtomicInteger();
            int[] roundsWhileWaiting = new int[1];
            List<Integer> events = Collections.synchronizedList(new ArrayList<>());
            LoggingTicker counter = new LoggingTicker(0, posIn(chunk, 2), new ArrayList<>(), 0) {
                @Override
                public void tick() {
                    rounds.incrementAndGet();
                }
            };
            sequence.thenExecute(() -> {
                level.addFreshEntity(ride);
                player.teleportTo(ride.getX(), ride.getY(), ride.getZ());
                level.addBlockEntityTicker(counter);
                CallbackBarrel.place(level, barrel, () -> work(100));
                for (int i = 0; i < 3; i++) {
                    level.setBlock(posIn(far, i), Blocks.BELL.defaultBlockState(), 2);
                    level.setBlockEntity(
                        new LoggingBell(i, posIn(far, i), events, new AtomicInteger(),
                            new AtomicReference<>()));
                }
            }).thenWaitUntil(() -> {
                need(index, chunk);
                helper.assertTrue(stateAt(index, chunk).containsEntity(player), "not in the region");
                helper.assertTrue(!level.getChunkSource().isPositionTicking(far.toLong()),
                    "the chunk still ticks");
                helper.assertTrue(player.startRiding(ride, true), "cannot ride");
            }).thenExecute(() -> {
                ride.millis = 60;
                level.scheduleTick(barrel, Blocks.BARREL, 1);
                for (int i = 0; i < 3; i++) {
                    level.blockEvent(posIn(far, i), Blocks.BELL, 1, 0);
                }
            }).thenExecuteFor(5, () -> need(index, chunk)).thenExecute(() ->
                rounds.set(0)
            ).thenExecuteFor(40, () -> need(index, chunk)).thenExecute(() -> {
                need(index, chunk);
                player.stopRiding();
                level.getServer().getPlayerList().remove(player);
                ride.discard();
                roundsWhileWaiting[0] = rounds.get();
                helper.assertTrue(events.isEmpty(), "block events ran in a chunk that does not tick");
                level.setChunkForced(far.x, far.z, true);
            }).thenWaitUntil(() ->
                helper.assertTrue(events.size() >= 3, "the block events have not run")
            ).thenIdle(5).thenExecute(() -> {
                need(index, chunk);
                counter.removed = true;
                level.removeBlock(barrel, false);
                for (int i = 0; i < 3; i++) {
                    level.removeBlock(posIn(far, i), false);
                }
                level.setChunkForced(far.x, far.z, false);
                release(level, chunk);
                helper.assertTrue(events.stream().sorted().toList().equals(List.of(0, 1, 2)),
                    "the block events ran as " + events);
                helper.assertTrue(roundsWhileWaiting[0] >= 5, "the rest of the region ticked "
                    + roundsWhileWaiting[0] + " times in 40 server ticks");
            }).thenSucceed();
        });
    }

    // Ticks due together run in the order they were scheduled in, which this number gives.
    public static void regionsNumberTheirTicksOneByOne(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        int perThread = 200_000;
        long before = level.nextSubTickCount();
        CompletableFuture<?>[] threads = IntStream.range(0, 4)
            .mapToObj(i -> CompletableFuture.runAsync(() -> {
                for (int n = 0; n < perThread; n++) {
                    level.nextSubTickCount();
                }
            })).toArray(CompletableFuture[]::new);
        CompletableFuture.allOf(threads).join();
        long given = level.nextSubTickCount() - before - 1L;
        helper.assertTrue(given >= 4L * perThread, "4 threads took " + 4 * perThread
            + " numbers, but only " + given + " were given out");
        helper.succeed();
    }

    public static void removedBlockEntitiesAreForgotten(GameTestHelper helper) {
        withOwnRegion(helper, 4224, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            // One leaves per tick: a tick can drop removed ones at its start or at its end.
            List<LoggingTicker> tickers = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                int lastTick = i + 3;
                AtomicInteger ticks = new AtomicInteger();
                tickers.add(new LoggingTicker(i, posIn(chunk, i), new ArrayList<>(), 0) {
                    @Override
                    public void tick() {
                        // While its region ticks, like most that are removed.
                        this.removed = ticks.incrementAndGet() == lastTick;
                    }
                });
            }
            sequence.thenExecute(() -> tickers.forEach(level::addBlockEntityTicker)).thenWaitUntil(() -> {
                need(index, chunk);
                helper.assertTrue(tickers.stream().allMatch(TickingBlockEntity::isRemoved),
                    "the block entities have not all ticked");
            }).thenExecuteFor(5, () -> need(index, chunk)).thenExecute(() -> {
                release(level, chunk);
                long held = tickers.stream().filter(knownTickers(index)::containsKey).count();
                helper.assertTrue(held == 0L,
                    "the index still holds " + held + " block entities that are gone");
            }).thenSucceed();
        });
    }

    // Looks for a point of interest, as villagers do, and notes in which of its own ticks it did.
    private static final class SearchingVillager extends Villager {

        private final BehaviorControl<PathfinderMob> search;
        private final List<Integer> searches = new ArrayList<>();

        private SearchingVillager(ServerLevel level, BlockPos pos,
                                  BehaviorControl<PathfinderMob> search) {
            super(EntityType.VILLAGER, level);
            this.search = search;
            setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        }

        @Override
        public void tick() {
            if (level() instanceof ServerLevel level
                && this.search.tryStart(level, this, level.getGameTime())) {
                this.searches.add(this.tickCount);
            }
            getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        }

        private int[] ticksBetweenSearches() {
            return IntStream.range(1, this.searches.size())
                .map(i -> this.searches.get(i) - this.searches.get(i - 1)).toArray();
        }
    }

    // Each search goes through all sections within 48 blocks. By the game time, a mob in a slow
    // region would search in nearly every tick, and the region would get slower still.
    public static void mobsDoNotSearchMoreOftenInASlowRegion(GameTestHelper helper) {
        withOwnRegion(helper, 6016, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            BlockPos pos = posIn(chunk, 0);
            AtomicInteger serverTicks = new AtomicInteger();
            LoggingTicker slow = new LoggingTicker(0, pos, new ArrayList<>(), 0) {
                @Override
                public void tick() {
                    // Not for ever: the main thread may be waiting for this region.
                    long giveUpAt = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(50L);
                    int end = serverTicks.get() + 4;
                    while (serverTicks.get() < end && System.nanoTime() < giveUpAt) {
                        Thread.yield();
                    }
                }
            };
            List<SearchingVillager> villagers = List.of(
                new SearchingVillager(level, pos, AcquirePoi.create(
                    type -> type.is(PoiTypes.MEETING), MemoryModuleType.MEETING_POINT, false,
                    Optional.empty())),
                new SearchingVillager(level, pos, SetClosestHomeAsWalkTarget.create(0.5F)));
            BlockPos bed = pos.offset(6, 0, 6);
            sequence.thenExecute(() -> {
                level.setBlock(bed, Blocks.RED_BED.defaultBlockState()
                    .setValue(BedBlock.PART, BedPart.HEAD), 2);
                level.addBlockEntityTicker(slow);
                villagers.forEach(level::addFreshEntity);
            }).thenWaitUntil(() -> {
                serverTicks.incrementAndGet();
                helper.assertTrue(villagers.stream().allMatch(villager -> villager.tickCount >= 400),
                    "the villagers are not done");
            }).thenExecute(() -> {
                index.awaitAllRegions();
                slow.removed = true;
                villagers.forEach(Entity::discard);
                level.setBlock(bed, Blocks.AIR.defaultBlockState(), 2);
                release(level, chunk);
                helper.assertTrue(serverTicks.get() >= 1200, "the region was not slow: " + serverTicks);
                for (SearchingVillager villager : villagers) {
                    int[] between = villager.ticksBetweenSearches();
                    // Vanilla draws from 20 to 39 for each pause.
                    IntSummaryStatistics pauses = Arrays.stream(between).summaryStatistics();
                    helper.assertTrue(pauses.getMin() >= 20 && pauses.getMax() <= 42
                            && pauses.getAverage() > 22.0 && pauses.getAverage() < 38.0,
                        "ticks between two searches: " + Arrays.toString(between));
                }
            }).thenSucceed();
        });
    }

    private static Map<?, ?> knownTickers(LevelRegionIndex index) {
        try {
            var positions = RegionalBlockEntities.class.getDeclaredField("tickerPositions");
            positions.setAccessible(true);
            return (Map<?, ?>) positions.get(index.blockEntities());
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }

    // The region has to stop in the middle of them, and takes fewer at once from then on.
    public static void ticksDueTogetherRunInOneTick(GameTestHelper helper) {
        withOwnRegion(helper, 4096, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            int many = 3000;
            List<BlockPos> barrels = IntStream.range(0, many)
                .mapToObj(i -> chunk.getBlockAt(i & 15, 110 + (i >> 8), i >> 4 & 15)).toList();
            AtomicInteger rounds = new AtomicInteger();
            List<Integer> ranIn = Collections.synchronizedList(new ArrayList<>());
            LoggingTicker counter = new LoggingTicker(0, posIn(chunk, 0), new ArrayList<>(), 0) {
                @Override
                public void tick() {
                    rounds.incrementAndGet();
                }
            };
            sequence.thenExecute(() -> {
                need(index, chunk);
                level.addBlockEntityTicker(counter);
                for (BlockPos pos : barrels) {
                    int millis = pos.equals(barrels.getFirst()) ? 80 : 0;
                    CallbackBarrel.place(level, pos, () -> {
                        work(millis);
                        ranIn.add(rounds.get());
                        if (ranIn.size() == many) {
                            level.scheduleTick(pos, Blocks.BARREL, 0);
                        }
                    });
                    level.scheduleTick(pos, Blocks.BARREL, 3);
                }
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                helper.assertTrue(ranIn.size() == many + 1, ranIn.size() + " ticks have run");
            }).thenExecute(() -> {
                need(index, chunk);
                counter.removed = true;
                barrels.forEach(pos -> level.removeBlock(pos, false));
                release(level, chunk);
                Set<Integer> ticks = new TreeSet<>(ranIn.subList(0, many));
                helper.assertTrue(ticks.size() == 1,
                    "ticks due together ran in " + ticks.size() + " ticks of the region");
                int later = ranIn.get(many) - ranIn.getFirst();
                helper.assertTrue(later == 1,
                    "a tick without a delay ran " + later + " ticks later instead of 1");
            }).thenSucceed();
        });
    }

    // Vanilla's pistons ask. The server's own phase says nothing about a region that runs on into the
    // next server tick.
    public static void workersKnowTheirPhase(GameTestHelper helper) {
        withOwnRegion(helper, 4352, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            BlockPos barrel = posIn(chunk, 40);
            List<Boolean> inBlockTicks = Collections.synchronizedList(new ArrayList<>());
            List<Boolean> inBlockEntities = Collections.synchronizedList(new ArrayList<>());
            List<LoggingTicker> asking = IntStream.range(0, 25)
                .<LoggingTicker>mapToObj(i -> new LoggingTicker(i, posIn(chunk, i), new ArrayList<>()) {
                    @Override
                    public void tick() {
                        super.tick();
                        inBlockEntities.add(level.isHandlingTick());
                    }
                }).toList();
            sequence.thenExecute(() -> {
                need(index, chunk);
                asking.forEach(level::addBlockEntityTicker);
                CallbackBarrel.place(level, barrel, () -> {
                    inBlockTicks.add(level.isHandlingTick());
                    level.scheduleTick(barrel, Blocks.BARREL, 1);
                });
                level.scheduleTick(barrel, Blocks.BARREL, 1);
                // Nobody needs the region, so it runs on.
            }).thenWaitUntil(() -> helper.assertTrue(inBlockEntities.size() >= 75,
                inBlockEntities.size() + " block entities have ticked")
            ).thenExecute(() -> {
                need(index, chunk);
                asking.forEach(ticker -> ticker.removed = true);
                level.removeBlock(barrel, false);
                release(level, chunk);
                helper.assertTrue(!inBlockTicks.isEmpty() && !inBlockTicks.contains(false),
                    "in the scheduled ticks it was " + inBlockTicks);
                helper.assertTrue(!inBlockEntities.contains(true), "it was on in "
                    + Collections.frequency(inBlockEntities, true) + " block entity ticks");
            }).thenSucceed();
        });
    }

    // A chunk that stops ticking before the region has got its turn makes it sit out that tick, even
    // if the chunk ticks again right away.
    public static void playersTickWhenTheirRegionSitsOut(GameTestHelper helper,
            BiFunction<ServerLevel, String, ServerPlayer> playerFactory) {
        withOwnRegion(helper, 4608, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            ChunkPos other = new ChunkPos(chunk.x, chunk.z + 64);
            forceTicking(level, other);
            ChunkPos edge = edgeOf(level, index, other);
            BlockPos barrel = posIn(edge, 0);
            ServerPlayer player = playerFactory.apply(level, "sits-out");
            BlockPos pos = posIn(chunk, 0);
            player.setNoGravity(true);
            List<Integer> counts = new ArrayList<>();
            AtomicBoolean done = new AtomicBoolean();
            int[] satOut = new int[1];
            sequence.thenExecute(() ->
                player.teleportTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5)
            ).thenWaitUntil(() -> {
                need(index, chunk);
                helper.assertTrue(stateAt(index, chunk).containsEntity(player), "not in the region");
                helper.assertTrue(level.isPositionEntityTicking(new ChunkPos(edge.x - 1, edge.z)
                    .getMiddleBlockPosition(0)), "the chunks beside the edge do not tick yet");
            }).thenExecute(() -> {
                // Unowned blocks tick on the main thread, right before the regions get their turns.
                CallbackBarrel.place(level, barrel, () -> {
                    if (!done.get()) {
                        level.scheduleTick(barrel, Blocks.BARREL, 10);
                        index.onChunkStatusChange(chunk.toLong(), false);
                        index.onChunkStatusChange(chunk.toLong(), true);
                    }
                });
                level.scheduleTick(barrel, Blocks.BARREL, 1);
            }).thenExecuteFor(100, () -> {
                player.connection.tick();
                counts.add(player.tickCount);
                satOut[0] += index.lastSkippedRegions() > 0 ? 1 : 0;
            }).thenExecute(() -> {
                need(index, chunk);
                done.set(true);
                level.removeBlock(barrel, false);
                unforceUpTo(level, other, edge);
                level.getServer().getPlayerList().remove(player);
                release(level, chunk, other);
                helper.assertTrue(satOut[0] >= 5, "the region sat out only " + satOut[0] + " ticks");
                List<Integer> steps = IntStream.range(1, counts.size())
                    .mapToObj(k -> counts.get(k) - counts.get(k - 1)).toList();
                helper.assertTrue(steps.stream().allMatch(step -> step == 1),
                    "the player ticked this often in each server tick: " + steps);
            }).thenSucceed();
        });
    }

    // With its neighbours. The main thread moves a piston this close to the edge of a region.
    private static List<ChunkPos> around(ChunkPos chunk) {
        return ChunkPos.rangeClosed(chunk, 1).toList();
    }

    // It ticks only some of its entities at a time, but its players always.
    public static void playersTickEveryTickInAThrottledRegion(GameTestHelper helper,
            BiFunction<ServerLevel, String, ServerPlayer> playerFactory) {
        withOwnRegion(helper, 2304, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            List<LoggingTicker> tickers = slowTickers(chunk);
            ServerPlayer player = playerFactory.apply(level, "throttled");
            BlockPos pos = posIn(chunk, 0);
            player.setNoGravity(true);
            int[] firstTick = new int[1];
            sequence.thenExecute(() -> {
                Config.adaptiveThrottling = true;
                tickers.forEach(level::addBlockEntityTicker);
                player.teleportTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            }).thenWaitUntil(() -> {
                need(index, chunk);
                helper.assertTrue(stateAt(index, chunk).containsEntity(player), "not in the region");
                helper.assertTrue(index.regionForChunk(chunk).tickDivisor() >= 3, "not throttled");
                firstTick[0] = player.tickCount;
            }).thenExecuteFor(40, () -> need(index, chunk)).thenExecute(() -> {
                need(index, chunk);
                int ticks = player.tickCount - firstTick[0];
                tickers.forEach(ticker -> ticker.removed = true);
                level.getServer().getPlayerList().remove(player);
                release(level, chunk);
                helper.assertTrue(ticks >= 37 && ticks <= 41,
                    "the player ticked " + ticks + " times in 40 server ticks");
            }).thenSucceed();
        });
    }

    // A falling block that only counts its ticks.
    private static final class CountingBlock extends FallingBlockEntity {

        private volatile int ticks;

        private CountingBlock(ServerLevel level, BlockPos pos) {
            super(EntityType.FALLING_BLOCK, level);
            this.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            this.setNoGravity(true);
        }

        @Override
        public void tick() {
            this.ticks++;
        }
    }

    // Makes an entity in every fourth pass of its region, with a block entity every other time, and
    // checks that they tick in each pass from the next one on.
    private static final class Creator extends LoggingTicker {

        private final ServerLevel level;
        private int age;
        private CountingBlock entity;
        @Nullable private LoggingTicker ticker;
        private List<Integer> tickerLog;
        private volatile int passes;
        private volatile String late;

        private Creator(ServerLevel level, BlockPos pos, int millis) {
            super(0, pos, new ArrayList<>(), millis);
            this.level = level;
        }

        @Override
        public void tick() {
            if (this.entity != null) {
                this.age++;
                // The new block entity comes after this one in the list.
                if (this.late == null
                    && (this.entity.ticks != this.age
                        || this.ticker != null && this.tickerLog.size() != this.age - 1)) {
                    this.late = this.age + " passes after they were made, the entity has ticked "
                        + this.entity.ticks + " times and the block entity " + this.tickerLog.size();
                }
            }
            if (this.age == 4 || this.entity == null) {
                boolean alone = this.ticker != null;
                removeMade();
                this.age = 0;
                this.entity = new CountingBlock(this.level, getPos().above(2));
                this.level.addFreshEntity(this.entity);
                this.tickerLog = new ArrayList<>();
                if (!alone) {
                    this.ticker = new LoggingTicker(0, getPos().above(), this.tickerLog, 0);
                    this.level.addBlockEntityTicker(this.ticker);
                }
            }
            // The region is still busy when the main thread starts its tick.
            super.tick();
            this.passes++;
        }

        private void removeMade() {
            if (this.entity != null) {
                this.entity.discard();
            }
            if (this.ticker != null) {
                this.ticker.removed = true;
                this.ticker = null;
            }
        }
    }

    // The region is always done just before the main thread starts it again, in the middle of the
    // server tick. What it made in its last tick has to be in the new one, or a contraption falls
    // behind the machine that moves it.
    public static void whatARegionMakesTicksInItsNextTick(GameTestHelper helper) {
        withOwnRegion(helper, 7680, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            ChunkPos other = new ChunkPos(chunk.x, chunk.z + 64);
            forceTicking(level, other);
            ChunkPos edge = edgeOf(level, index, other);
            Creator creator = new Creator(level, posIn(chunk, 0), 20);
            AtomicInteger waits = new AtomicInteger();
            LoggingTicker mainThread = new LoggingTicker(0, posIn(edge, 0), new ArrayList<>(), 0) {
                @Override
                public void tick() {
                    long start = System.nanoTime();
                    while (stateAt(index, chunk).isInFlight()
                        && System.nanoTime() - start < TimeUnit.SECONDS.toNanos(5L)) {
                        waits.incrementAndGet();
                        LockSupport.parkNanos(100_000L);
                    }
                }
            };
            sequence.thenWaitUntil(() -> assertTicking(helper, index, other)).thenExecute(() -> {
                helper.assertTrue(index.regionForChunk(edge) == null, "the edge is in a region");
                level.addBlockEntityTicker(creator);
                level.addBlockEntityTicker(mainThread);
            }).thenWaitUntil(() -> helper.assertTrue(creator.passes >= 40, "still in the first passes")
            ).thenExecute(() -> {
                need(index, chunk);
                creator.removed = true;
                mainThread.removed = true;
                creator.removeMade();
                unforceUpTo(level, other, edge);
                release(level, chunk, other);
                helper.assertTrue(waits.get() > 0, "the main thread never saw the region busy");
                helper.assertTrue(creator.late == null, creator.late);
            }).thenSucceed();
        });
    }

    // While an update from the same region still waits for another one. For NeoForge, which has a
    // step between making a block entity and its first tick.
    public static void aNewBlockEntityIsLoadedBeforeItTicks(GameTestHelper helper,
            BiFunction<BlockPos, Runnable, BlockEntity> loadable) {
        withOwnRegion(helper, 8192, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            BlockPos pos = posIn(chunk, 2);
            AtomicBoolean mayUpdate = new AtomicBoolean();
            AtomicBoolean loaded = new AtomicBoolean();
            AtomicBoolean loadedInTime = new AtomicBoolean();
            AtomicInteger passes = new AtomicInteger();
            LoggingTicker maker = new LoggingTicker(0, posIn(chunk, 0), new ArrayList<>(), 0) {
                @Override
                public void tick() {
                    int pass = passes.incrementAndGet();
                    if (pass == 1) {
                        DeferredMainThreadWork.deferWhen(
                            MainThreadBoundaries.Boundary.CROSS_REGION_WRITES, mayUpdate::get,
                            () -> { });
                        level.setBlock(pos, Blocks.BELL.defaultBlockState(), Block.UPDATE_ALL);
                        level.setBlockEntity(loadable.apply(pos, () -> loaded.set(true)));
                    } else if (pass == 2) {
                        loadedInTime.set(loaded.get());
                    }
                }
            };
            sequence.thenExecute(() -> level.addBlockEntityTicker(maker)
            ).thenWaitUntil(() -> helper.assertTrue(passes.get() >= 2, "still in the first pass")
            ).thenExecute(() -> {
                need(index, chunk);
                mayUpdate.set(true);
                maker.removed = true;
                level.removeBlock(pos, false);
                release(level, chunk);
                helper.assertTrue(loadedInTime.get(), "the block entity was not loaded in time");
            }).thenSucceed();
        });
    }

    private static final class Spike extends ArmorStand {

        private int ticks;

        private Spike(ServerLevel level) {
            super(EntityType.ARMOR_STAND, level);
        }

        @Override
        public void tick() {
            if ((this.ticks++ & 1) == 0) {
                work(100);
            }
        }
    }

    // Ticks on the main thread, and makes an entity in every fifth tick.
    private static final class MainThreadMaker extends Marker {

        private int age;
        private int behind;
        private int made;
        private CountingBlock entity;
        private volatile boolean onWorker;
        private String late;

        private MainThreadMaker(ServerLevel level) {
            super(EntityType.MARKER, level);
        }

        @Override
        public void tick() {
            this.onWorker |= RegionWorkers.isWorkerThread();
            if (this.entity != null) {
                this.age++;
                // Once is fine: the region can stop between the two.
                this.behind += this.entity.ticks < this.age ? 1 : 0;
                if (this.behind > 1 && this.late == null) {
                    this.late = this.age + " ticks after it was made, the entity has ticked "
                        + this.entity.ticks + " times";
                }
            }
            if (this.entity == null || this.age == 4) {
                removeMade();
                this.age = 0;
                this.behind = 0;
                this.made++;
                this.entity = new CountingBlock((ServerLevel) level(), blockPosition().above(2));
                level().addFreshEntity(this.entity);
            }
        }

        private void removeMade() {
            if (this.entity != null) {
                this.entity.discard();
            }
        }
    }

    // Every other pass stops before the maker. Its tick from the rest of that pass and the one from
    // the next pass then wait for the main thread together.
    public static void whatTheMainThreadMakesKeepsInStep(GameTestHelper helper) {
        withOwnRegion(helper, 8064, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            Spike spike = new Spike(level);
            MainThreadMaker maker = new MainThreadMaker(level);
            sequence.thenExecute(() -> {
                MainThreadTypes.configureEntities(List.of("minecraft:marker"));
                for (Entity entity : List.of(spike, maker)) {
                    entity.setPos(chunk.getMiddleBlockPosition(0).getCenter());
                    level.addFreshEntity(entity);
                }
            }).thenWaitUntil(() -> {
                need(index, chunk);
                helper.assertTrue(maker.made >= 20, "still in the first ticks");
            }).thenExecute(() -> {
                need(index, chunk);
                MainThreadTypes.configureEntities(Config.mainThreadEntities);
                spike.discard();
                maker.discard();
                maker.removeMade();
                release(level, chunk);
                helper.assertTrue(!maker.onWorker, "the maker ticked on a worker");
                helper.assertTrue(maker.late == null, maker.late);
            }).thenSucceed();
        });
    }

    // The main thread stops all regions in the middle of the server tick, for work that must not run
    // beside any of them. They go on in the same server tick.
    public static void aStoppedRegionGoesOnInTheSameTick(GameTestHelper helper) {
        withOwnRegion(helper, 7936, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            ChunkPos other = new ChunkPos(chunk.x, chunk.z + 64);
            forceTicking(level, other);
            ChunkPos edge = edgeOf(level, index, other);
            List<LoggingTicker> slow = slowTickers(chunk);
            AtomicInteger stops = new AtomicInteger();
            LoggingTicker mainThread = new LoggingTicker(0, posIn(edge, 0), new ArrayList<>(), 0) {
                @Override
                public void tick() {
                    if (stateAt(index, chunk).isInFlight()) {
                        DeferredMainThreadWork.deferGlobal(
                            MainThreadBoundaries.Boundary.MOD_COMPATIBILITY,
                            stops::incrementAndGet);
                    }
                }
            };
            int[] ticks = new int[2];
            sequence.thenWaitUntil(() -> assertTicking(helper, index, other)).thenExecute(() -> {
                helper.assertTrue(index.regionForChunk(edge) == null, "the edge is in a region");
                slow.forEach(level::addBlockEntityTicker);
                level.addBlockEntityTicker(mainThread);
            }).thenWaitUntil(() -> {
                if (stops.get() > 0) {
                    ticks[0]++;
                    ticks[1] += stateAt(index, chunk).isInFlight() ? 0 : 1;
                }
                helper.assertTrue(stops.get() >= 40, "still in the first ticks");
            }).thenExecute(() -> {
                need(index, chunk);
                mainThread.removed = true;
                slow.forEach(ticker -> ticker.removed = true);
                unforceUpTo(level, other, edge);
                release(level, chunk, other);
                helper.assertTrue(ticks[1] * 5 < ticks[0], "the region sat out "
                    + ticks[1] + " of " + ticks[0] + " server ticks");
            }).thenSucceed();
        });
    }

    public static void aLateRegionStartsBetweenServerTicks(GameTestHelper helper) {
        withOwnRegion(helper, 8064, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            List<Integer> log = Collections.synchronizedList(new ArrayList<>());
            List<LoggingTicker> slow = IntStream.range(0, 25)
                .mapToObj(i -> new LoggingTicker(i, posIn(chunk, i), log)).toList();
            AtomicBoolean startedTwice = new AtomicBoolean();
            sequence.thenExecute(() -> slow.forEach(level::addBlockEntityTicker)
            ).thenWaitUntil(() -> {
                RegionTickState state = stateAt(index, chunk);
                boolean missedItsTurn = state.isInFlight()
                    && state.gateTick() < RegionTracker.currentTick();
                helper.assertTrue(missedItsTurn, "it got a turn in this tick");
                while (state.isInFlight()) {
                    LockSupport.parkNanos(100_000L);
                }
                index.startLateTurns();
                // Work of another test that needs all regions can keep it from starting.
                helper.assertTrue(state.isInFlight(), "it did not start");
                need(index, chunk);
                index.startLateTurns();
                startedTwice.set(state.isInFlight());
            }).thenExecuteAfter(10, () -> {
                need(index, chunk);
                slow.forEach(ticker -> ticker.removed = true);
                release(level, chunk);
                helper.assertTrue(!startedTwice.get(), "it started twice in one server tick");
                for (int i = 0; i < log.size(); i++) {
                    helper.assertTrue(log.get(i) == i % slow.size(),
                        "step " + i + " ran unit " + log.get(i));
                }
            }).thenSucceed();
        });
    }

    // The region ends one tick and starts the next in the same turn.
    public static void whatASlowRegionMakesTicksInItsNextTick(GameTestHelper helper) {
        withOwnRegion(helper, 7808, (index, chunk, sequence) -> {
            ServerLevel level = helper.getLevel();
            List<LoggingTicker> slow = slowTickers(chunk);
            Creator creator = new Creator(level, posIn(chunk, 40), 0);
            AtomicInteger unfinished = new AtomicInteger();
            sequence.thenExecute(() -> {
                slow.forEach(level::addBlockEntityTicker);
                level.addBlockEntityTicker(creator);
            }).thenWaitUntil(() -> {
                needInTime(index, chunk);
                if (stateAt(index, chunk).isUnfinished()) {
                    unfinished.incrementAndGet();
                }
                helper.assertTrue(creator.passes >= 40, "still in the first passes");
            }).thenExecute(() -> {
                need(index, chunk);
                creator.removed = true;
                slow.forEach(ticker -> ticker.removed = true);
                creator.removeMade();
                release(level, chunk);
                helper.assertTrue(unfinished.get() > 10, "the region was behind in only "
                    + unfinished.get() + " ticks");
                helper.assertTrue(creator.late == null, creator.late);
            }).thenSucceed();
        });
    }

    // About two and a half server ticks of work.
    private static List<LoggingTicker> slowTickers(ChunkPos chunk) {
        List<Integer> log = Collections.synchronizedList(new ArrayList<>());
        return IntStream.range(0, 25)
            .mapToObj(i -> new LoggingTicker(i, posIn(chunk, i), log)).toList();
    }
}
