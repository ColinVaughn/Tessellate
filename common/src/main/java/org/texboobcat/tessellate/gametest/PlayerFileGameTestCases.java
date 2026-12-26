package org.texboobcat.tessellate.gametest;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.stats.Stat;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelResource;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.stream.IntStream;

/** What mods ask for when they make fake players on several workers at once. */
public final class PlayerFileGameTestCases {

    private static final int THREADS = 8;
    private static final int PATHS = 2_000;
    private static final int PLAYERS = 200;

    private PlayerFileGameTestCases() {
    }

    // Two threads that asked for a new path at once threw a ConcurrentModificationException.
    public static void pathsInTheSaveFromManyThreads(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        together(thread -> {
            for (int i = 0; i < PATHS; i++) {
                String name = "tessellate-test-" + thread + "-" + i;
                if (!server.getWorldPath(new LevelResource(name)).endsWith(name)) {
                    throw new AssertionError("wrong path for " + name);
                }
            }
        });
        helper.succeed();
    }

    // Each thread used to get a counter of its own, and all but the last one's counts were lost.
    public static void playersWithTheSameIdShareTheirStats(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        for (int i = 0; i < PLAYERS; i++) {
            Player player = helper.makeMockPlayer(GameType.SURVIVAL);
            ServerStatsCounter[] counters = new ServerStatsCounter[THREADS];
            CyclicBarrier start = new CyclicBarrier(THREADS);
            together(thread -> {
                try {
                    start.await(30L, TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new AssertionError(failure);
                }
                counters[thread] = server.getPlayerList().getPlayerStats(player);
            });
            for (ServerStatsCounter counter : counters) {
                helper.assertTrue(counter == counters[0], "two counters for one player");
            }
        }
        helper.succeed();
    }

    // Two threads that added to a stat at once both wrote what one of them made it.
    public static void statsAddedFromManyThreads(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        ServerStatsCounter counter =
            helper.getLevel().getServer().getPlayerList().getPlayerStats(player);
        Stat<?> stat = Stats.CUSTOM.get(Stats.JUMP);
        together(thread -> {
            for (int i = 0; i < PATHS; i++) {
                counter.increment(player, stat, 1);
            }
        });
        helper.assertTrue(counter.getValue(stat) == THREADS * PATHS,
            "counted " + counter.getValue(stat) + " of " + THREADS * PATHS);
        helper.succeed();
    }

    private static void together(IntConsumer body) {
        List<CompletableFuture<Void>> threads = IntStream.range(0, THREADS)
            .mapToObj(thread -> CompletableFuture.runAsync(() -> body.accept(thread), work -> {
                Thread own = new Thread(work, "tessellate-player-file-test");
                own.setDaemon(true);
                own.start();
            })).toList();
        threads.forEach(thread -> thread.orTimeout(60L, TimeUnit.SECONDS).join());
    }
}
