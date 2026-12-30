package org.texboobcat.tessellate.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.entity.EntityInLevelCallback;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.Visibility;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.util.AbortableIterationConsumer;
import org.texboobcat.tessellate.region.RegionShardedEntityStorage;

import java.util.ArrayList;
import java.util.List;

// Searches and ray casts as made by extremely fast mobs or projectiles.
public final class LongSearchGameTestCases {

    private static final double FAR = 1.0E9;
    private static final long MOST_NANOS = 2_000_000_000L;

    private LongSearchGameTestCases() {
    }

    public static void aRayOutOfTheWorldEndsSoon(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        // Above the barriers around the test.
        BlockPos stone = helper.absolutePos(new BlockPos(0, 30, 0));
        level.setBlockAndUpdate(stone, Blocks.STONE.defaultBlockState());
        Vec3 inStoneColumn = Vec3.atCenterOf(stone);
        Vec3 above = inStoneColumn.add(0.0, 3.0, 0.0);
        long start = System.nanoTime();

        Vec3 up = above.add(5.0, FAR, 0.0);
        BlockHitResult miss = clip(level, above, up);
        if (miss.getType() != HitResult.Type.MISS || !miss.getLocation().equals(up)
                || !miss.getBlockPos().equals(BlockPos.containing(up))
                || miss.getDirection() != Direction.DOWN) {
            helper.fail("a ray up into nothing ended at " + miss.getLocation());
        }
        expectStone(helper, stone, clip(level, above, above.add(0.0, -FAR, 0.0)));
        // A ray from outside the world must still hit blocks inside it.
        Vec3 sky = new Vec3(above.x, 5000.0, above.z);
        expectStone(helper, stone, clip(level, sky, sky.add(0.0, -FAR, 0.0)));
        Vec3 deep = new Vec3(above.x, -5000.0, above.z);
        if (clip(level, deep, deep.add(0.0, FAR, 0.0)).getType() != HitResult.Type.BLOCK) {
            helper.fail("a ray from below the world hit nothing");
        }

        checkTime(helper, start);
        helper.succeed();
    }

    private static BlockHitResult clip(ServerLevel level, Vec3 from, Vec3 to) {
        return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
            ClipContext.Fluid.NONE, CollisionContext.empty()));
    }

    private static void expectStone(GameTestHelper helper, BlockPos stone, BlockHitResult hit) {
        if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(stone)) {
            helper.fail("a ray down did not hit the stone at " + stone + " but "
                + helper.getLevel().getBlockState(hit.getBlockPos()) + " at " + hit.getBlockPos()
                + " " + hit.getType() + " " + hit.getLocation());
        }
    }

    // Only Lithium is slow here and finds sections twice. Without it, this checks the order.
    public static void aTallSearchFindsEachSectionOnce(GameTestHelper helper) {
        RegionShardedEntityStorage<Entity> storage = new RegionShardedEntityStorage<>(
            Entity.class, chunk -> Visibility.TICKING, 3);
        List<Entity> entities = new ArrayList<>();
        for (double y : new double[] {-3000.0, -20.0, 5.0, 100.0, 5000.0}) {
            for (double x : new double[] {-8.0, 8.0}) {
                Entity boat = EntityType.BOAT.create(helper.getLevel());
                boat.setPos(x, y, -8.0);
                boat.setLevelCallback(EntityInLevelCallback.NULL);
                storage.getOrCreateSection(
                    SectionPos.asLong(boat.blockPosition())).add(boat);
                entities.add(boat);
            }
        }
        long start = System.nanoTime();
        List<EntitySection<Entity>> found = search(storage,
            new AABB(-9.0, -FAR, -9.0, 9.0, FAR, -7.0));
        if (found.size() != entities.size() || found.stream().distinct().count() != found.size()) {
            helper.fail("found " + found.size() + " sections of " + entities.size());
        }
        List<EntitySection<Entity>> low = search(storage,
            new AABB(-9.0, -40.0, -9.0, 9.0, 120.0, -7.0));
        found.retainAll(low);
        if (low.size() != 6 || !found.equals(low)) {
            helper.fail("a tall search goes through the sections in another order");
        }
        if (search(storage, new AABB(-9.0, 200.0, -9.0, 9.0, FAR, -7.0)).size() != 2) {
            helper.fail("a tall search found sections below its box");
        }
        int[] visited = new int[1];
        storage.forEachAccessibleNonEmptySection(new AABB(-9.0, -FAR, -9.0, 9.0, FAR, -7.0), section -> {
            visited[0]++;
            return AbortableIterationConsumer.Continuation.ABORT;
        });
        if (visited[0] != 1) {
            helper.fail("a tall search went on after it was told to stop");
        }
        checkTime(helper, start);
        helper.succeed();
    }

    private static List<EntitySection<Entity>> search(RegionShardedEntityStorage<Entity> storage,
                                                      AABB box) {
        List<EntitySection<Entity>> found = new ArrayList<>();
        storage.forEachAccessibleNonEmptySection(box, section -> {
            found.add(section);
            return AbortableIterationConsumer.Continuation.CONTINUE;
        });
        return found;
    }

    private static void checkTime(GameTestHelper helper, long start) {
        long nanos = System.nanoTime() - start;
        if (nanos > MOST_NANOS) {
            helper.fail("took " + nanos / 1_000_000L + " ms");
        }
    }
}
