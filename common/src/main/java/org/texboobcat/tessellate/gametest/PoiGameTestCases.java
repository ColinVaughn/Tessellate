package org.texboobcat.tessellate.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

/** A level has one store of points of interest, which the villagers of every region search. */
public final class PoiGameTestCases {

    private static final int SEARCHERS = 6;
    private static final int RADIUS = 16 * 20;
    private static final int CHANGES = 20_000;

    private PoiGameTestCases() {
    }

    // Each thread searches chunks nobody has searched before, so all of them fill the same map.
    public static void searchesFarApartRunTogether(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        PoiManager points = level.getPoiManager();
        CyclicBarrier start = new CyclicBarrier(SEARCHERS);
        // Not in chunks another run of the test world has used: those are in the map already.
        BlockPos origin = new BlockPos(level.random.nextInt(1000) * 1024, 64, 4_000_000);
        List<CompletableFuture<Void>> searches = IntStream.range(0, SEARCHERS)
            .mapToObj(i -> onOwnThread(() -> {
                BlockPos center = origin.offset(i * 4 * RADIUS, 0, 0);
                start.await(10L, TimeUnit.SECONDS);
                if (points.getInSquare(type -> true, center, RADIUS, PoiManager.Occupancy.ANY)
                        .findAny().isPresent()) {
                    throw new AssertionError("a point of interest in an empty chunk near "
                        + center);
                }
                points.sectionsToVillage(SectionPos.of(center));
            })).toList();
        searches.forEach(PoiGameTestCases::join);
        helper.succeed();
    }

    // Vanilla changes the points on the main thread, also for a block that a worker changed.
    public static void searchWhilePointsChange(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        PoiManager points = level.getPoiManager();
        BlockPos kept = helper.absolutePos(BlockPos.ZERO).atY(200);
        Holder<PoiType> meeting = BuiltInRegistries.POINT_OF_INTEREST_TYPE
            .getHolderOrThrow(PoiTypes.MEETING);
        List<Holder<PoiType>> others = List.of(
            BuiltInRegistries.POINT_OF_INTEREST_TYPE.getHolderOrThrow(PoiTypes.HOME),
            BuiltInRegistries.POINT_OF_INTEREST_TYPE.getHolderOrThrow(PoiTypes.LODESTONE),
            BuiltInRegistries.POINT_OF_INTEREST_TYPE.getHolderOrThrow(PoiTypes.LIGHTNING_ROD));
        points.add(kept, meeting);
        AtomicBoolean done = new AtomicBoolean();
        List<CompletableFuture<Void>> searches = IntStream.range(0, SEARCHERS)
            .mapToObj(i -> onOwnThread(() -> {
                while (!done.get()) {
                    List<BlockPos> found = points.getInRange(type -> type.is(PoiTypes.MEETING),
                        kept, 8, PoiManager.Occupancy.ANY).map(PoiRecord::getPos).toList();
                    if (!found.equals(List.of(kept))) {
                        throw new AssertionError("found " + found);
                    }
                    points.getInRange(type -> true, kept, 8, PoiManager.Occupancy.ANY).count();
                    points.exists(kept, type -> true);
                    points.sectionsToVillage(SectionPos.of(kept));
                }
            })).toList();
        try {
            for (int i = 0; i < CHANGES; i++) {
                BlockPos pos = kept.offset(0, 1 + i % 4, 0);
                points.add(pos, others.get(i % others.size()));
                points.remove(pos);
            }
        } finally {
            done.set(true);
        }
        searches.forEach(PoiGameTestCases::join);
        points.remove(kept);
        helper.succeed();
    }

    public static void theDistanceToAVillageFollowsThePoints(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        PoiManager points = level.getPoiManager();
        BlockPos pos = new BlockPos(level.random.nextInt(1000) * 1024, 64, 4_500_000);
        SectionPos beside = SectionPos.of(pos).offset(2, 0, 0);
        int far = points.sectionsToVillage(beside);
        points.add(pos, BuiltInRegistries.POINT_OF_INTEREST_TYPE
            .getHolderOrThrow(PoiTypes.MEETING));
        // Only a claimed point counts as a village.
        points.take(type -> true, (type, at) -> true, pos, 1);
        int near = points.sectionsToVillage(beside);
        int nearAgain = points.sectionsToVillage(beside);
        points.remove(pos);
        int farAgain = points.sectionsToVillage(beside);
        // Vanilla returns 7 for sections it never tracked and 6 for ones out of range.
        helper.assertTrue(far == 7 && near == 2 && nearAgain == 2 && farAgain == 6,
            "the distances were " + List.of(far, near, nearAgain, farAgain));
        helper.succeed();
    }

    private interface Body {
        void run() throws Exception;
    }

    private static CompletableFuture<Void> onOwnThread(Body body) {
        CompletableFuture<Void> result = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            try {
                body.run();
                result.complete(null);
            } catch (Throwable failure) {
                result.completeExceptionally(failure);
            }
        }, "tessellate-poi-test");
        thread.setDaemon(true);
        thread.start();
        return result;
    }

    private static void join(CompletableFuture<Void> search) {
        search.orTimeout(60L, TimeUnit.SECONDS).join();
    }
}
