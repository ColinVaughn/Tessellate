package org.texboobcat.tessellate.gametest;

import it.unimi.dsi.fastutil.objects.ObjectCollection;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.ChunkPos;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.TrackedEntityMap;

import java.util.Set;
import java.util.function.BiFunction;

public final class EntityTrackingGameTestCases {

    private static final int FAR = 480;

    private EntityTrackingGameTestCases() {
    }

    public static void aPlayerSeesWhatIsAroundIt(GameTestHelper helper,
            BiFunction<ServerLevel, String, ServerPlayer> mockPlayerFactory) {
        ServerLevel level = helper.getLevel();
        BlockPos here = helper.absolutePos(BlockPos.ZERO).above(2);
        BlockPos there = here.offset(FAR, 0, 0);
        ArmorStand stand = EntityType.ARMOR_STAND.create(level);
        stand.setNoGravity(true);
        stand.setPos(here.getX() + 0.5, here.getY(), here.getZ() + 0.5);
        level.addFreshEntity(stand);
        ServerPlayer player = mockPlayerFactory.apply(level, "test-tracking-player");
        go(level, player, there);
        Runnable comeAndSee = () -> {
            go(level, player, here);
            helper.assertTrue(sees(level, player, stand), "not seen yet");
        };
        helper.startSequence()
            .thenWaitUntil(comeAndSee)
            .thenExecute(() -> go(level, player, there))
            // The look comes in the next tick of the level.
            .thenExecuteAfter(2, () -> helper.assertTrue(!sees(level, player, stand),
                "still sees what is far away"))
            .thenWaitUntil(comeAndSee)
            .thenExecute(() -> {
                level.getServer().getPlayerList().remove(player);
                helper.assertTrue(!sees(level, player, stand), "seen by a player who left");
                stand.discard();
            })
            .thenSucceed();
    }

    public static void theIndexFollowsEntities(GameTestHelper helper,
            BiFunction<ServerLevel, String, ServerPlayer> mockPlayerFactory) {
        ServerLevel level = helper.getLevel();
        BlockPos here = helper.absolutePos(BlockPos.ZERO).above(2);
        ArmorStand stand = EntityType.ARMOR_STAND.create(level);
        stand.setNoGravity(true);
        stand.setPos(here.getX() + 0.5, here.getY(), here.getZ() + 0.5);
        level.addFreshEntity(stand);
        ServerPlayer player = mockPlayerFactory.apply(level, "test-index-player");
        TrackedEntityMap map = tracked(level);
        ChunkPos at = stand.chunkPosition();
        Narrowing narrowing = new Narrowing(map);
        helper.startSequence()
            // Narrowing starts once vanilla reports an entity that changed sections.
            .thenExecute(() -> stand.setPos(stand.getX(), stand.getY() + 16.0, stand.getZ()))
            .thenIdle(2)
            .thenExecute(() -> stand.setPos(stand.getX(), stand.getY() - 16.0, stand.getZ()))
            .thenIdle(2)
            .thenExecute(() -> go(level, player, here.offset(FAR, 0, 0)))
            // A player's first look always covers all entities.
            .thenExecute(() -> map.near(player))
            // Periodic full looks can hide the narrowing, so retry.
            .thenWaitUntil(() -> {
                narrowing.afterTick();
                boolean aside = player.getBlockZ() < here.getZ() + 8;
                go(level, player, here.offset(FAR, 0, aside ? 16 : 0));
                helper.assertTrue(narrowing.inTick, "a tick looks at all entities");
                Config.parallelEntityTracking = false;
                level.getChunkSource().move(player);
                Config.parallelEntityTracking = true;
                narrowing.afterMove();
                helper.assertTrue(narrowing.inMove, "a player's move looks at all entities");
            })
            .thenExecute(() -> {
                Object entry = map.get(stand.getId());
                helper.assertTrue(map.near(player) != null, "still looks at all entities");
                helper.assertTrue(!finds(map, player, entry), "found from far away");
                TrackedEntityMap.FarChunks before = TrackedEntityMap.setFarChunks(
                    (in, chunkX, chunkZ) -> chunkX == at.x && chunkZ == at.z);
                map.moved(entry, at.x, at.z);
                TrackedEntityMap.setFarChunks(before);
                helper.assertTrue(finds(map, player, entry), "not seen from everywhere");
                stand.setPos(stand.getX(), stand.getY() + 16.0, stand.getZ());
            })
            .thenIdle(2)
            .thenExecute(() -> {
                Object entry = map.get(stand.getId());
                helper.assertTrue(!finds(map, player, entry), "did not notice that it moved");
                ChunkPos there = player.chunkPosition();
                map.moved(entry, there.x, there.z);
                ObjectCollection<Object> near = map.near(player);
                helper.assertTrue(near.contains(entry), "not found where it is");
                map.remove(stand.getId());
                helper.assertTrue(!near.contains(entry), "still there after its removal");
                map.moved(entry, there.x, there.z);
                helper.assertTrue(!finds(map, player, entry), "came back after its removal");
                stand.discard();
                level.getServer().getPlayerList().remove(player);
            })
            .thenSucceed();
    }

    private static final class Narrowing {
        private final TrackedEntityMap map;
        private long before = Long.MAX_VALUE;
        private boolean inMove;
        private boolean inTick;

        private Narrowing(TrackedEntityMap map) {
            this.map = map;
        }

        private void afterTick() {
            this.inTick |= this.map.narrowed() > this.before;
            this.before = this.map.narrowed();
        }

        private void afterMove() {
            this.inMove |= this.map.narrowed() > this.before;
            this.before = this.map.narrowed();
        }
    }

    private static boolean finds(TrackedEntityMap map, ServerPlayer player, Object entry) {
        return map.near(player).contains(entry);
    }

    static TrackedEntityMap tracked(ServerLevel level) {
        return ((TrackedEntityMap.Access) level.getChunkSource().chunkMap)
            .tessellate$trackedEntities();
    }

    // Entities only appear in sent chunks, and nothing ticks a mock player's connection.
    static void go(ServerLevel level, ServerPlayer player, BlockPos pos) {
        player.connection.chunkSender.onChunkBatchReceivedByClient(64.0F);
        player.connection.chunkSender.sendNextChunks(player);
        player.absMoveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 1.5, 0.0F, 0.0F);
        level.getChunkSource().move(player);
    }

    static boolean sees(ServerLevel level, ServerPlayer player, Entity entity) {
        Set<?> viewers = ((TrackedEntityMap.Tracked) tracked(level).get(entity.getId()))
            .tessellate$seenBy();
        return viewers.contains(player.connection);
    }
}
