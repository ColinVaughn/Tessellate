package org.texboobcat.tessellate.neoforge.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.texboobcat.tessellate.guard.RegionThreadContext;
import org.texboobcat.tessellate.neoforge.WorkerBlockSnapshots;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.MainThreadCalls;
import org.texboobcat.tessellate.region.Region;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** NeoForge's record of placed blocks, while regions change blocks too. */
@GameTestHolder("minecraft")
@PrefixGameTestTemplate(false)
public final class BlockSnapshotGameTests {

    private BlockSnapshotGameTests() {
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 100, batch = "blockSnapshots")
    public static void aRegionsBlocksAreNotRecordedWithAPlacement(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(BlockPos.ZERO).above(3);
        // As while a player's item places its blocks.
        level.captureBlockSnapshots = true;
        try {
            onWorker(helper, pos, () -> level.setBlockAndUpdate(pos,
                Blocks.GOLD_BLOCK.defaultBlockState()));
            helper.assertTrue(level.capturedBlockSnapshots.isEmpty(),
                "a worker's block was recorded with the placement");
        } finally {
            level.captureBlockSnapshots = false;
            level.capturedBlockSnapshots.clear();
        }
        helper.assertTrue(level.getBlockState(pos).is(Blocks.GOLD_BLOCK), "the block is missing");
        level.removeBlock(pos, false);
        helper.succeed();
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 100, batch = "blockSnapshots")
    public static void anItemUsedByARegionPlacesItsBlock(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos below = helper.absolutePos(BlockPos.ZERO).above(3);
        level.setBlockAndUpdate(below, Blocks.STONE.defaultBlockState());
        // Shared with the main thread, whose own placement must not lose its record.
        level.restoringBlockSnapshots = true;
        try {
            onWorker(helper, below, () -> new ItemStack(Items.GOLD_BLOCK).useOn(new UseOnContext(
                level, null, InteractionHand.MAIN_HAND, new ItemStack(Items.GOLD_BLOCK),
                new BlockHitResult(below.getCenter(), Direction.UP, below, false))));
            helper.assertTrue(level.restoringBlockSnapshots && !level.captureBlockSnapshots
                && level.capturedBlockSnapshots.isEmpty(), "a worker changed the level's record");
        } finally {
            level.restoringBlockSnapshots = false;
        }
        helper.assertTrue(level.getBlockState(below.above()).is(Blocks.GOLD_BLOCK),
            "the item placed nothing");
        level.removeBlock(below.above(), false);
        level.removeBlock(below, false);
        helper.succeed();
    }

    private static void onWorker(GameTestHelper helper, BlockPos pos, Runnable change) {
        LevelRegionIndex index = RegionTracker.index(helper.getLevel());
        index.leaseChunk(ChunkPos.asLong(pos));
        Region region = index.regionForChunk(new ChunkPos(pos));
        helper.assertTrue(region != null, "test chunk has no region owner");
        RegionWorkers.runAllAndWait(List.of(() -> {
            RegionThreadContext.enter(region, index.levelKey());
            try {
                change.run();
            } finally {
                RegionThreadContext.exit();
            }
        }, () -> { }));
        RegionTracker.quiesceAndDrain();
    }

    // In the middle of a placement, a worker can wait for a chunk. The placement goes on after that.
    @GameTest(template = "bastion/blocks/air", timeoutTicks = 100, batch = "blockSnapshots")
    public static void aPlacementGoesOnAfterAWaitForAChunk(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos far = helper.absolutePos(BlockPos.ZERO).offset(0, 0, 7680 * 16);
        long loaded = MainThreadCalls.loadedChunks();
        AtomicBoolean capturing = new AtomicBoolean();
        RegionWorkers.runAllAndWait(List.of(() -> {
            WorkerBlockSnapshots.setCapturing(level, true);
            level.getBlockState(far);
            capturing.set(WorkerBlockSnapshots.capturing(false));
            WorkerBlockSnapshots.setCapturing(level, false);
        }, () -> { }));
        helper.assertTrue(MainThreadCalls.loadedChunks() > loaded, "it did not wait");
        helper.assertTrue(capturing.get(), "the placement ended with the wait");
        helper.succeed();
    }
}
