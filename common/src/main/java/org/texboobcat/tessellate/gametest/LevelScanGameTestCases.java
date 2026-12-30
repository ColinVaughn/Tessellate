package org.texboobcat.tessellate.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.commands.FillBiomeCommand;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LocalMobCapCalculator;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.chunk.LevelChunk;
import org.texboobcat.tessellate.mixin.ChunkMapInvoker;
import org.texboobcat.tessellate.mixin.NaturalSpawnerSpawnStateInvoker;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.TickingChunkSet;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BiFunction;

public final class LevelScanGameTestCases {

    private static final int COWS = 14;

    private LevelScanGameTestCases() {
    }

    private static void sameLimits(GameTestHelper helper, NaturalSpawner.SpawnState ours,
                                   NaturalSpawner.SpawnState vanilla, BlockPos at) {
        NaturalSpawnerSpawnStateInvoker our = (NaturalSpawnerSpawnStateInvoker) ours;
        NaturalSpawnerSpawnStateInvoker their = (NaturalSpawnerSpawnStateInvoker) vanilla;
        ChunkPos chunk = new ChunkPos(at);
        helper.assertTrue(!their.tessellate$localCaps().canSpawn(MobCategory.CREATURE, chunk),
            "vanilla lets more cows spawn near the player");
        helper.assertTrue(their.tessellate$localCaps().canSpawn(MobCategory.MONSTER, chunk),
            "vanilla does not find the player");
        for (MobCategory category : MobCategory.values()) {
            helper.assertTrue(our.tessellate$localCaps().canSpawn(category, chunk)
                == their.tessellate$localCaps().canSpawn(category, chunk),
                "not vanilla's limit near a player for " + category);
        }
        double cost = their.tessellate$potential().getPotentialEnergyChange(at.above(3), 1.0);
        helper.assertTrue(cost > 0.0, "vanilla has no spawn cost for the skeletons");
        helper.assertTrue(Math.abs(cost
            - our.tessellate$potential().getPotentialEnergyChange(at.above(3), 1.0)) < 1.0E-9,
            "not vanilla's spawn costs");
    }

    // Chunks must be added in the tick they start ticking. Otherwise the slow walk finds them up to
    // a second later and falls back to scanning every chunk each tick.
    public static void theSetHasEveryChunkThatTicks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ChunkMap chunkMap = level.getChunkSource().chunkMap;
        TickingChunkSet set = ((TickingChunkSet.Access) chunkMap).tessellate$tickingChunks();
        ChunkPos far = new ChunkPos(helper.absolutePos(BlockPos.ZERO).offset(640, 0, 640));
        level.setChunkForced(far.x, far.z, true);

        helper.onEachTick(() -> {
            LongOpenHashSet known = new LongOpenHashSet(set.positions());
            boolean farTicks = false;
            for (ChunkHolder holder : ((ChunkMapInvoker) chunkMap).tessellate$getChunks()) {
                if (holder.getTickingChunk() == null) {
                    continue;
                }
                if (!known.contains(holder.getPos().toLong())) {
                    level.setChunkForced(far.x, far.z, false);
                    helper.fail("the set misses the ticking chunk " + holder.getPos());
                }
                farTicks |= holder.getPos().equals(far);
            }
            if (farTicks) {
                level.setChunkForced(far.x, far.z, false);
                helper.assertTrue(((LevelRegionIndex.RegionalChunkAccess) level.getChunkSource())
                    .tessellate$chunksAnnounceTicking(), "a chunk did not say that it ticks");
                helper.succeed();
            }
        });
    }

    public static void severalThreadsCountTheMobsLikeVanilla(GameTestHelper helper,
            BiFunction<ServerLevel, String, ServerPlayer> mockPlayerFactory) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = mockPlayerFactory.apply(level, "test-census-player");
        // The helper spawns persistent mobs, which vanilla does not count.
        List<Entity> made = new ArrayList<>();
        BlockPos at = helper.absolutePos(new BlockPos(1, 2, 1));
        player.absMoveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0.0F, 0.0F);
        level.getChunkSource().move(player);
        // More cows than the cap near one player.
        List<EntityType<?>> types = new ArrayList<>(Collections.nCopies(COWS, EntityType.COW));
        types.add(EntityType.ARMOR_STAND);
        // These have a spawn cost in this biome.
        types.addAll(List.of(EntityType.SKELETON, EntityType.SKELETON, EntityType.SKELETON));
        Holder<Biome> biome = level.getBiome(at);
        FillBiomeCommand.fill(level, at, at, level.registryAccess()
            .registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.SOUL_SAND_VALLEY));
        for (EntityType<?> type : types) {
            Entity entity = type.create(level);
            entity.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
            if (entity instanceof Mob mob) {
                mob.setNoAi(true);
            }
            level.addFreshEntity(entity);
            made.add(entity);
        }
        ((Mob) made.get(0)).setPersistenceRequired();

        helper.runAfterDelay(2, () -> {
            ServerChunkCache chunks = level.getChunkSource();
            NaturalSpawner.SpawnState vanilla = NaturalSpawner.createState(1,
                level.getAllEntities(), (pos, consumer) -> {
                    LevelChunk chunk = chunks.getChunkNow(ChunkPos.getX(pos), ChunkPos.getZ(pos));
                    if (chunk != null) {
                        consumer.accept(chunk);
                    }
                }, new LocalMobCapCalculator(chunks.chunkMap));
            helper.assertTrue(vanilla.getMobCategoryCounts().getInt(MobCategory.CREATURE)
                >= COWS - 1,
                "vanilla did not count the cows: " + vanilla.getMobCategoryCounts());

            for (int parts : new int[] {1, 2, 7}) {
                NaturalSpawner.SpawnState ours = ((LevelRegionIndex.RegionalChunkAccess) chunks)
                    .tessellate$countMobs(parts);
                helper.assertTrue(
                    ours.getMobCategoryCounts().equals(vanilla.getMobCategoryCounts()),
                    parts + " part(s) counted " + ours.getMobCategoryCounts() + ", vanilla "
                        + vanilla.getMobCategoryCounts());
                sameLimits(helper, ours, vanilla, at);
            }
            made.forEach(Entity::discard);
            FillBiomeCommand.fill(level, at, at, biome);
            level.getServer().getPlayerList().remove(player);
            helper.succeed();
        });
    }
}
