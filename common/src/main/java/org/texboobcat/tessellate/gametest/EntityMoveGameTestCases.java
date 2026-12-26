package org.texboobcat.tessellate.gametest;

import com.mojang.authlib.GameProfile;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementRewards;
import net.minecraft.advancements.CriteriaTriggers;
import net.minecraft.advancements.critereon.ImpossibleTrigger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.StructureTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.RandomSequences;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.behavior.SleepInBed;
import net.minecraft.world.entity.ai.goal.DoorInteractGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.MoveToBlockGoal;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.animal.Bee;
import net.minecraft.world.entity.animal.Wolf;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;
import org.texboobcat.tessellate.guard.RegionThreadContext;
import org.texboobcat.tessellate.region.CompatibilityTicks;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.Region;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Entities that leave the loaded chunks, or were moved far away, while their region ticks. */
public final class EntityMoveGameTestCases {

    private EntityMoveGameTestCases() {
    }

    // Stops the path halfway through the check, as another region's worker can.
    public static void aPathMayEndWhileABlockChangeReadsIt(GameTestHelper helper) {
        Mob mob = EntityType.ZOMBIE.create(helper.getLevel());
        BlockPos start = helper.absolutePos(BlockPos.ZERO);
        boolean[] ends = new boolean[1];
        Path path = new Path(List.of(new Node(start.getX(), start.getY(), start.getZ()),
            new Node(start.getX() + 3, start.getY(), start.getZ())), start.east(3), true) {
            @Override
            public boolean isDone() {
                if (ends[0]) {
                    mob.getNavigation().stop();
                }
                return super.isDone();
            }
        };
        mob.setPos(Vec3.atBottomCenterOf(start));
        mob.getNavigation().moveTo(path, 1.0);
        helper.assertTrue(mob.getNavigation().getPath() == path, "the mob did not take the path");
        ends[0] = true;
        mob.getNavigation().shouldRecomputePath(start.east());
        helper.assertTrue(mob.getNavigation().getPath() == null, "the path did not end");
        helper.succeed();
    }

    public static void aMoveIntoAnUnloadedChunkStaysParallel(GameTestHelper helper) {
        BlockPos target = unloaded(helper, 700);
        Entity entity = spawn(helper, EntityType.EXPERIENCE_ORB, null);

        onWorker(helper, () ->
            entity.setPos(target.getX() + 0.5, target.getY(), target.getZ() + 0.5));

        helper.assertTrue(entity.blockPosition().equals(target), "the entity did not move");
        entity.discard();
        helper.succeed();
    }

    // A deployer, say. The constructor looks for a place to stand all around the world spawn.
    public static void aFakePlayerIsMadeFarFromLoadedSpawnChunks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        GameRules.IntegerValue radius =
            level.getGameRules().getRule(GameRules.RULE_SPAWN_RADIUS);
        int before = radius.get();
        radius.set(5000, level.getServer());
        try {
            onWorker(helper, () -> new ServerPlayer(level.getServer(), level,
                new GameProfile(UUID.randomUUID(), "tessellate-fake"),
                ClientInformation.createDefault()));
        } finally {
            radius.set(before, level.getServer());
        }
        helper.succeed();
    }

    // Shot out of a cannon, say. It reads blocks on the way and where it ends up.
    public static void aFastEntityLeavesTheLoadedChunks(GameTestHelper helper) {
        BlockPos target = unloaded(helper, 900);
        PrimedTnt tnt = spawn(helper, EntityType.TNT, null);
        // Above everything that other tests build.
        tnt.setPos(tnt.getX(), 200.0, tnt.getZ());
        double distance = target.getX() + 0.5 - tnt.getX();
        tnt.setFuse(1000);
        tnt.setDeltaMovement(distance, 0.0, 0.0);
        tnt.fallDistance = 5.0F;

        tickOnWorker(helper, tnt);

        helper.assertTrue(tnt.chunkPosition().equals(new ChunkPos(target)), "the TNT is at "
            + tnt.position());
        tnt.discard();
        helper.succeed();
    }

    // As if a Sable structure under it had teleported: much further than its own speed.
    public static void aCarriedEntityFallsThroughUnloadedChunks(GameTestHelper helper) {
        BlockPos target = unloaded(helper, 850);
        PrimedTnt tnt = spawn(helper, EntityType.TNT, null);
        tnt.setPos(tnt.getX(), 200.0, tnt.getZ());
        Vec3 carried = new Vec3(target.getX() + 0.5 - tnt.getX(), -1.0, 0.0);
        tnt.setDeltaMovement(Vec3.ZERO);
        tnt.fallDistance = 5.0F;

        onWorker(helper, () -> CompatibilityTicks.tickEntity(tnt, ticked -> {
            ticked.setOldPosAndRot();
            ticked.move(MoverType.SELF, carried);
        }));

        helper.assertTrue(tnt.chunkPosition().equals(new ChunkPos(target)), "the TNT is at "
            + tnt.position());
        // There may have been water on the way. The last block of the fall comes after it.
        helper.assertTrue(tnt.fallDistance <= 1.0F, "it still falls from " + tnt.fallDistance);

        // Nothing was missing here, and there is only air.
        BlockPos start = helper.absolutePos(BlockPos.ZERO);
        tnt.setPos(start.getX() + 0.5, 200.0, start.getZ() + 0.5);
        tnt.fallDistance = 5.0F;
        onWorker(helper, () -> CompatibilityTicks.tickEntity(tnt, ticked -> {
            ticked.setOldPosAndRot();
            ticked.move(MoverType.SELF, new Vec3(0.0, -2.0, 0.0));
        }));
        helper.assertTrue(tnt.fallDistance >= 7.0F, "its fall was broken: " + tnt.fallDistance);
        tnt.discard();
        helper.succeed();
    }

    // Between blocks at random places, against a look at every block in the box of the whole move.
    public static void aLongMoveStopsWhereVanillaStopsIt(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos start = helper.absolutePos(BlockPos.ZERO).atY(200);
        RandomSource random = RandomSource.create(42L);
        List<BlockPos> placed = new ArrayList<>();
        BlockState[] kinds = {Blocks.STONE.defaultBlockState(), Blocks.OAK_FENCE.defaultBlockState(),
            Blocks.STONE_SLAB.defaultBlockState(), Blocks.LADDER.defaultBlockState()};
        for (int i = 0; i < 1500; i++) {
            BlockPos pos = start.offset(random.nextInt(70) - 35, random.nextInt(70) - 35,
                random.nextInt(70) - 35);
            level.setBlock(pos, kinds[random.nextInt(kinds.length)], Block.UPDATE_CLIENTS
                | Block.UPDATE_KNOWN_SHAPE);
            placed.add(pos);
        }
        List<Boat> boats = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            Boat boat = new Boat(level, start.getX() + random.nextInt(70) - 35,
                165 + random.nextInt(70), start.getZ() + random.nextInt(70) - 35);
            boat.setNoGravity(true);
            level.addFreshEntity(boat);
            boats.add(boat);
        }
        Zombie zombie = new Zombie(level);
        zombie.setNoAi(true);
        int stopped = 0;
        int stepped = 0;
        String wrong = null;
        for (int i = 0; i < 300 && wrong == null; i++) {
            zombie.setPos(start.getX() + random.nextDouble() * 4.0, 200.0 + random.nextDouble() * 4.0,
                start.getZ() + random.nextDouble() * 4.0);
            Vec3 move = new Vec3((random.nextDouble() - 0.5) * 70.0,
                (random.nextDouble() - 0.5) * 70.0, (random.nextDouble() - 0.5) * 70.0);
            AABB box = zombie.getBoundingBox();
            zombie.setOnGround(i % 2 == 0);
            Vec3 unstepped = vanillaCollide(move, box, vanillaColliders(level, zombie,
                box.expandTowards(move)));
            Vec3 expected = vanillaStepUp(level, zombie, move, unstepped);
            Vec3 before = zombie.position();
            zombie.move(MoverType.SELF, move);
            Vec3 actual = zombie.position().subtract(before);
            stopped += expected.equals(move) ? 0 : 1;
            stepped += expected.equals(unstepped) ? 0 : 1;
            wrong = expected.distanceToSqr(actual) < 1.0E-10 ? null
                : move + " from " + box + ": " + actual + ", not " + expected;
        }
        boats.forEach(Entity::discard);
        placed.forEach(pos -> level.setBlock(pos, Blocks.AIR.defaultBlockState(),
            Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE));
        helper.assertTrue(wrong == null, wrong);
        helper.assertTrue(stopped > 100, "only " + stopped + " moves were stopped");
        helper.assertTrue(stepped > 5, "only " + stepped + " moves stepped up");

        // Vanilla takes seconds for this, and minutes for a move as far as a thrown structure goes.
        moveFar(helper, zombie, start, new Vec3(1500.0, 150.0, 1500.0), 0.0F);
        // While it falls, it looks for water all along the way, which may not be loaded.
        moveFar(helper, zombie, start, new Vec3(-300.0, 50.0, -300.0), 0.0F);
        moveFar(helper, zombie, start, new Vec3(0.0, 80.0, 0.0), 10.0F);
        helper.succeed();
    }

    private static void moveFar(GameTestHelper helper, Entity entity, BlockPos start, Vec3 far,
                                float fallAfter) {
        entity.setPos(Vec3.atBottomCenterOf(start));
        loadEnd(helper.getLevel(), entity, far);
        entity.fallDistance = 10.0F;
        long before = System.nanoTime();
        entity.move(MoverType.SELF, far);
        long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - before);
        Vec3 moved = entity.position().subtract(Vec3.atBottomCenterOf(start));
        helper.assertTrue(moved.distanceToSqr(far) < 1.0E-10,
            "on its way by " + far + " it was stopped at " + moved);
        helper.assertTrue(millis < 1000L, "the way by " + far + " took " + millis + " ms");
        helper.assertTrue(entity.fallDistance == fallAfter,
            "after the way by " + far + " it had fallen " + entity.fallDistance);
    }

    // The end of a move looks at the blocks there.
    private static void loadEnd(ServerLevel level, Entity entity, Vec3 move) {
        ChunkPos end = new ChunkPos(BlockPos.containing(entity.position().add(move)));
        ChunkPos.rangeClosed(end, 1).forEach(chunk -> level.getChunk(chunk.x, chunk.z));
    }

    // It looks for water on the way that it has made.
    public static void concretePowderFliesFarWithoutLoadingTheWay(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos start = helper.absolutePos(BlockPos.ZERO).atY(250);
        FallingBlockEntity powder = FallingBlockEntity.fall(level, start,
            Blocks.WHITE_CONCRETE_POWDER.defaultBlockState());
        for (Vec3 far : List.of(new Vec3(-400.0, 0.0, 0.0), new Vec3(0.0, 0.0, -1500.0))) {
            powder.setPos(Vec3.atBottomCenterOf(start));
            powder.setDeltaMovement(far);
            // Else it looks for water on the way before it moves, too.
            powder.fallDistance = 0.0F;
            loadEnd(level, powder, far);
            BlockPos halfway = BlockPos.containing(powder.position().add(far.scale(0.5)));
            boolean before = isLoaded(level, halfway);
            powder.setOldPosAndRot();
            powder.tick();
            double left = powder.position().distanceTo(Vec3.atBottomCenterOf(start).add(far));
            helper.assertTrue(left < 1.0 && powder.isAlive(), "it ended " + left + " blocks away");
            helper.assertTrue(!before && !isLoaded(level, halfway),
                "halfway by " + far + " a chunk is loaded, as before: " + before);
        }
        powder.discard();
        helper.succeed();
    }

    // As in Entity.collide.
    private static Vec3 vanillaStepUp(ServerLevel level, Entity entity, Vec3 move, Vec3 allowed) {
        boolean lands = move.y != allowed.y && move.y < 0.0;
        boolean blocked = move.x != allowed.x || move.z != allowed.z;
        if (!blocked || !lands && !entity.onGround()) {
            return allowed;
        }
        AABB from = lands ? entity.getBoundingBox().move(0.0, allowed.y, 0.0)
            : entity.getBoundingBox();
        AABB box = from.expandTowards(move.x, entity.maxUpStep(), move.z);
        List<VoxelShape> shapes = vanillaColliders(level, entity,
            lands ? box : box.expandTowards(0.0, -1.0E-5F, 0.0));
        shapes.addAll(level.getEntityCollisions(entity,
            entity.getBoundingBox().expandTowards(move)));
        for (float height : vanillaStepHeights(shapes, from.minY, entity.maxUpStep(),
            (float) allowed.y)) {
            Vec3 stepped = vanillaCollide(new Vec3(move.x, height, move.z), from, shapes);
            if (stepped.horizontalDistanceSqr() > allowed.horizontalDistanceSqr()) {
                return stepped.add(0.0, from.minY - entity.getBoundingBox().minY, 0.0);
            }
        }
        return allowed;
    }

    private static TreeSet<Float> vanillaStepHeights(List<VoxelShape> shapes, double from,
                                                     float highest, float without) {
        TreeSet<Float> heights = new TreeSet<>();
        for (VoxelShape shape : shapes) {
            for (double y : shape.getCoords(Direction.Axis.Y)) {
                float height = (float) (y - from);
                if (height >= 0.0F && height <= highest && height != without) {
                    heights.add(height);
                }
            }
        }
        return heights;
    }

    private static List<VoxelShape> vanillaColliders(ServerLevel level, Entity entity, AABB box) {
        List<VoxelShape> shapes = new ArrayList<>(level.getEntityCollisions(entity, box));
        level.getBlockCollisions(entity, box).forEach(shapes::add);
        return shapes;
    }

    // As Entity.collideWithShapes.
    private static Vec3 vanillaCollide(Vec3 move, AABB from, List<VoxelShape> shapes) {
        double y = Shapes.collide(Direction.Axis.Y, from, shapes, move.y);
        AABB box = from.move(0.0, y, 0.0);
        if (Math.abs(move.x) < Math.abs(move.z)) {
            double z = Shapes.collide(Direction.Axis.Z, box, shapes, move.z);
            return new Vec3(Shapes.collide(Direction.Axis.X, box.move(0.0, 0.0, z), shapes, move.x),
                y, z);
        }
        double x = Shapes.collide(Direction.Axis.X, box, shapes, move.x);
        return new Vec3(x, y, Shapes.collide(Direction.Axis.Z, box.move(x, 0.0, 0.0), shapes, move.z));
    }

    // It rides something that has left it behind, as a vehicle on a Sable structure can.
    public static void aPassengerFarFromItsVehicleStaysParallel(GameTestHelper helper) {
        BlockPos target = unloaded(helper, 950);
        Entity vehicle = spawn(helper, EntityType.ARMOR_STAND, null);
        PrimedTnt passenger = spawn(helper, EntityType.TNT, null);
        passenger.setFuse(1000);
        helper.assertTrue(passenger.startRiding(vehicle, true), "the TNT does not ride");

        onWorker(helper, () -> {
            passenger.setPos(target.getX() + 0.5, 200.0, target.getZ() + 0.5);
            passenger.fallDistance = 5.0F;
            CompatibilityTicks.tickEntity(vehicle, helper.getLevel()::tickNonPassenger);
        });

        helper.assertTrue(passenger.distanceTo(vehicle) < 5.0F, "the TNT is at "
            + passenger.position());
        passenger.discard();
        vehicle.discard();
        helper.succeed();
    }

    // The owner has just been teleported, and the chunks there are still to load.
    public static void aPetWhoseOwnerIsFarAwayStaysParallel(GameTestHelper helper) {
        BlockPos target = unloaded(helper, 750);
        ArmorStand owner = EntityType.ARMOR_STAND.create(helper.getLevel());
        owner.setPos(target.getX() + 0.5, target.getY(), target.getZ() + 0.5);
        Wolf pet = new Wolf(EntityType.WOLF, helper.getLevel()) {
            @Override
            public LivingEntity getOwner() {
                return owner;
            }
        };
        BlockPos start = helper.absolutePos(BlockPos.ZERO).above(2);
        pet.setPos(start.getX() + 0.5, start.getY(), start.getZ() + 0.5);

        onWorker(helper, pet::tryToTeleportToOwner);

        helper.assertTrue(pet.blockPosition().equals(start), "the pet is at " + pet.position());
        helper.succeed();
    }

    // A cartographer that levels up, say. The structure is far away.
    public static void aRegionFindsAStructureWithoutItsChunk(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerChunkCache chunks = level.getChunkSource();
        HolderSet<Structure> villages = level.registryAccess()
            .registryOrThrow(Registries.STRUCTURE).getTag(StructureTags.VILLAGE).orElseThrow();
        BlockPos far = helper.absolutePos(BlockPos.ZERO).offset(100_000, 0, 0);
        List<BlockPos> found = new ArrayList<>();
        Consumer<Boolean> find = skipKnown -> onWorker(helper, () -> found.add(chunks.getGenerator()
            .findNearestMapStructure(level, villages, far, 100, skipKnown).getFirst()));

        find.accept(false);

        // The test world generates no structures.
        BlockPos pos = found.get(0);
        ChunkAccess chunk = level.getChunk(pos.getX() >> 4, pos.getZ() >> 4,
            ChunkStatus.STRUCTURE_STARTS);
        chunks.getGenerator().createStructures(level.registryAccess(), chunks.getGeneratorState(),
            level.structureManager(), chunk, level.getStructureManager());
        List<StructureStart> starts = chunk.getAllStarts().values().stream()
            .filter(StructureStart::isValid).toList();
        helper.assertTrue(starts.size() == 1, "there is no village at " + pos);
        level.onStructureStartsAvailable(chunk);

        find.accept(true);
        find.accept(true);

        helper.assertTrue(found.get(1).equals(pos), "found another one at " + found.get(1));
        helper.assertTrue(starts.get(0).getReferences() == 1, "it counts "
            + starts.get(0).getReferences() + " maps");
        helper.assertFalse(found.get(2).equals(pos), "the second map leads to the same village");

        for (int round = 0; round < 20; round++) {
            Set<BlockPos> together = ConcurrentHashMap.newKeySet();
            CyclicBarrier start = new CyclicBarrier(4);
            Runnable map = () -> {
                awaitOthers(start);
                together.add(chunks.getGenerator()
                    .findNearestMapStructure(level, villages, far, 100, true).getFirst());
            };
            RegionWorkers.runAllAndWait(List.of(map, map, map, map));
            helper.assertTrue(together.size() == 4, "four maps lead to " + together);
        }
        helper.succeed();
    }

    // Loot tables of all regions share them. This broke the map and then every roll on the server.
    public static void regionsShareScoresAndAdvancements(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Scoreboard board = new Scoreboard();
        Objective kills = board.addObjective("kills", ObjectiveCriteria.DUMMY,
            Component.literal("kills"), ObjectiveCriteria.RenderType.INTEGER, false, null);
        ScoreHolder scorer = ScoreHolder.forNameOnly("someone");
        Runnable score = () -> {
            for (int kill = 0; kill < 20_000; kill++) {
                board.getOrCreatePlayerScore(scorer, kills).increment();
            }
        };
        RegionWorkers.runAllAndWait(List.of(score, score, score, score));
        int total = board.getOrCreatePlayerScore(scorer, kills).get();
        helper.assertTrue(total == 80_000, "kills got lost: " + total);

        ServerPlayer player = new ServerPlayer(level.getServer(), level,
            new GameProfile(UUID.randomUUID(), "advancing"), ClientInformation.createDefault());
        AdvancementHolder twoParts = Advancement.Builder.advancement()
            .addCriterion("a", CriteriaTriggers.IMPOSSIBLE.createCriterion(
                new ImpossibleTrigger.TriggerInstance()))
            .addCriterion("b", CriteriaTriggers.IMPOSSIBLE.createCriterion(
                new ImpossibleTrigger.TriggerInstance()))
            .rewards(AdvancementRewards.Builder.experience(1))
            .build(ResourceLocation.parse("test:two_parts"));
        PlayerAdvancements advancements = player.getAdvancements();
        int rounds = 3000;
        for (int round = 1; round <= rounds; round++) {
            CyclicBarrier together = new CyclicBarrier(2);
            RegionWorkers.runAllAndWait(List.of(
                () -> awardTogether(advancements, twoParts, "a", together),
                () -> awardTogether(advancements, twoParts, "b", together)));
            helper.assertTrue(player.totalExperience == round,
                "round " + round + " gave " + player.totalExperience + " rewards in all");
            advancements.revoke(twoParts, "a");
            advancements.revoke(twoParts, "b");
        }
        helper.succeed();
    }

    private static void awardTogether(PlayerAdvancements advancements, AdvancementHolder advancement,
                                      String criterion, CyclicBarrier together) {
        awaitOthers(together);
        advancements.award(advancement, criterion);
    }

    private static void awaitOthers(CyclicBarrier together) {
        try {
            together.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static void regionsShareRandomSequences(GameTestHelper helper) {
        int workers = 4;
        int keys = 5000;
        RandomSequences sequences = new RandomSequences(1L);
        List<Runnable> tasks = new ArrayList<>();
        for (int worker = 0; worker < workers; worker++) {
            int own = worker;
            tasks.add(() -> {
                for (int key = 0; key < keys; key++) {
                    sequences.get(ResourceLocation.parse("test:shared" + key)).nextInt();
                    sequences.get(ResourceLocation.parse("test:own" + own + "_" + key)).nextInt();
                }
            });
        }
        RegionWorkers.runAllAndWait(tasks);

        int[] count = new int[1];
        sequences.forAllSequences((key, sequence) -> count[0]++);
        helper.assertTrue(count[0] == keys * (workers + 1), "there are " + count[0]);
        helper.assertTrue(RegionTracker.parallelAllowed(), "a worker failed");
        helper.succeed();
    }

    // Its explosion must find the blocks there, and what each of them withstands.
    public static void aFastEntityExplodesWhereNothingIsLoaded(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos target = helper.absolutePos(BlockPos.ZERO).offset(16 * 1000, 0, 0).atY(200);
        BlockPos stone = target.below(2);
        BlockPos obsidian = stone.east();
        level.setBlockAndUpdate(stone, Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(obsidian, Blocks.OBSIDIAN.defaultBlockState());
        helper.startSequence().thenWaitUntil(() ->
            helper.assertFalse(isLoaded(level, target), "the far chunk is still loaded")
        ).thenExecute(() -> {
            PrimedTnt tnt = spawn(helper, EntityType.TNT, null);
            tnt.setPos(tnt.getX(), 200.0, tnt.getZ());
            tnt.setDeltaMovement(target.getX() + 0.5 - tnt.getX(), 0.0, 0.0);
            tnt.setFuse(1);

            tickOnWorker(helper, tnt);

            helper.assertTrue(tnt.isRemoved(), "the TNT did not explode");
            helper.assertTrue(level.getBlockState(stone).isAir(), "the stone is still there");
            helper.assertTrue(level.getBlockState(obsidian).is(Blocks.OBSIDIAN),
                "the obsidian is gone");
        }).thenSucceed();
    }

    // The mob was carried or teleported away since.
    public static void aMobFarFromWhatItRemembersStaysParallel(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos far = unloaded(helper, 800);

        Villager villager = spawn(helper, EntityType.VILLAGER, null);
        villager.getBrain().setMemory(MemoryModuleType.HOME, GlobalPos.of(level.dimension(), far));
        onWorker(helper, () -> helper.assertFalse(
            new SleepInBed().tryStart(level, villager, level.getGameTime()), "the villager sleeps"));

        CompoundTag saved = new CompoundTag();
        saved.put("hive_pos", NbtUtils.writeBlockPos(far));
        saved.putBoolean("HasNectar", true);
        Bee bee = spawn(helper, EntityType.BEE, saved);
        Goal goToHive = bee.getGoalSelector().getAvailableGoals().stream()
            .map(WrappedGoal::getGoal).filter(Bee.BeeGoToHiveGoal.class::isInstance)
            .findFirst().orElseThrow();
        onWorker(helper, () -> helper.assertFalse(goToHive.canUse(), "the bee flies to its hive"));

        Zombie zombie = spawn(helper, EntityType.ZOMBIE, null);
        BlockPos at = zombie.blockPosition();
        Path path = new Path(new ArrayList<>(List.of(
            new Node(at.getX(), at.getY(), at.getZ()),
            new Node(at.getX() + 1, at.getY(), at.getZ()))), at.east(), true);
        zombie.getNavigation().moveTo(path, 1.0);
        path.replaceNode(0, new Node(far.getX(), far.getY(), far.getZ()));
        path.replaceNode(1, new Node(far.getX() + 1, far.getY(), far.getZ()));
        onWorker(helper, () -> zombie.getNavigation().tick());
        helper.assertTrue(zombie.getMoveControl().getWantedX() > far.getX(),
            "the zombie does not follow its path");

        RememberedTarget target = new RememberedTarget(zombie, far);
        onWorker(helper, () ->
            helper.assertFalse(target.canContinueToUse(), "the zombie goes on to its target"));
        RememberedDoor door = new RememberedDoor(zombie, far);
        onWorker(helper, () -> helper.assertFalse(door.isOpen(), "the door is open"));

        // In its first tick it would go to the bed.
        tickOnWorker(helper, villager);
        villager.setSleepingPos(far);
        tickOnWorker(helper, villager);
        helper.assertFalse(villager.isSleeping(), "the villager is asleep without a bed");

        helper.assertFalse(isLoaded(level, far), "a chunk was loaded");
        List.of(villager, bee, zombie).forEach(Entity::discard);
        helper.succeed();
    }

    private static final class RememberedTarget extends MoveToBlockGoal {

        private RememberedTarget(PathfinderMob mob, BlockPos target) {
            super(mob, 1.0, 8);
            this.blockPos = target;
        }

        @Override
        protected boolean isValidTarget(LevelReader level, BlockPos pos) {
            return !level.getBlockState(pos).isAir();
        }
    }

    private static final class RememberedDoor extends DoorInteractGoal {

        private RememberedDoor(Mob mob, BlockPos door) {
            super(mob);
            this.doorPos = door;
            this.hasDoor = true;
        }

        @Override
        protected boolean isOpen() {
            return super.isOpen();
        }
    }

    private static BlockPos unloaded(GameTestHelper helper, int chunksAway) {
        BlockPos pos = helper.absolutePos(BlockPos.ZERO).above(2).offset(16 * chunksAway, 0, 0);
        helper.assertFalse(isLoaded(helper.getLevel(), pos), "the far chunk is loaded already");
        return pos;
    }

    private static boolean isLoaded(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null;
    }

    private static <T extends Entity> T spawn(GameTestHelper helper, EntityType<T> type,
                                              CompoundTag saved) {
        T entity = type.create(helper.getLevel());
        if (saved != null) {
            entity.load(saved);
        }
        BlockPos start = helper.absolutePos(BlockPos.ZERO).above(2);
        entity.setPos(start.getX() + 0.5, start.getY(), start.getZ() + 0.5);
        helper.getLevel().addFreshEntity(entity);
        return entity;
    }

    private static void tickOnWorker(GameTestHelper helper, Entity entity) {
        onWorker(helper, () -> CompatibilityTicks.tickEntity(entity, ticked -> {
            ticked.setOldPosAndRot();
            ticked.tick();
        }));
    }

    // Runs it as part of the test's region, which must not need a chunk that is not loaded.
    private static void onWorker(GameTestHelper helper, Runnable task) {
        LevelRegionIndex index = RegionTracker.index(helper.getLevel());
        BlockPos start = helper.absolutePos(BlockPos.ZERO);
        index.leaseChunk(ChunkPos.asLong(start));
        Region region = index.regionForChunk(new ChunkPos(start));
        helper.assertTrue(region != null, "test chunk has no region owner");
        long unavailable = RegionTracker.unavailableChunks();

        RegionWorkers.runAllAndWait(List.of(() -> {
            RegionThreadContext.enter(region, index.levelKey());
            try {
                task.run();
            } finally {
                RegionThreadContext.exit();
            }
        }, () -> { }));
        RegionTracker.quiesceAndDrain();

        helper.assertTrue(RegionTracker.unavailableChunks() == unavailable
            && RegionTracker.parallelAllowed(), "a worker requested an unloaded chunk");
    }
}
