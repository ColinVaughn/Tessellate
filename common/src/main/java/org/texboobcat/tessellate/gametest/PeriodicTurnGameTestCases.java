package org.texboobcat.tessellate.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DaylightDetectorBlock;
import net.minecraft.world.level.block.TrialSpawnerBlock;
import net.minecraft.world.level.block.VaultBlock;
import net.minecraft.world.level.block.entity.BeaconBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.ConduitBlockEntity;
import net.minecraft.world.level.block.entity.DaylightDetectorBlockEntity;
import net.minecraft.world.level.block.entity.TrialSpawnerBlockEntity;
import net.minecraft.world.level.block.entity.trialspawner.PlayerDetector;
import net.minecraft.world.level.block.entity.trialspawner.TrialSpawnerState;
import net.minecraft.world.level.block.entity.vault.VaultBlockEntity;
import net.minecraft.world.level.block.entity.vault.VaultConfig;
import net.minecraft.world.level.block.entity.vault.VaultState;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

// Block entities that act on every so many game ticks, ticked only in odd ones as in a region at
// half rate. No turn falls on an odd tick.
// Some of the hooks for testing trial spawners are marked for removal.
@SuppressWarnings("removal")
public final class PeriodicTurnGameTestCases {

    private static final long TEST_TICKS = 170L;

    private PeriodicTurnGameTestCases() {
    }

    public static void periodicBlockEntitiesTakeMissedTurns(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(BlockPos.ZERO).above(4);
        BlockPos detectorPos = base.east(5);
        BlockPos conduitPos = base.south(6);
        for (BlockPos pos : BlockPos.betweenClosed(base.offset(-1, 0, -1), base.offset(1, 0, 1))) {
            level.setBlock(pos, Blocks.IRON_BLOCK.defaultBlockState(), 2);
        }
        buildConduitFrame(level, conduitPos);
        // The beam starts at the block itself. Its own block entity ticks like any other, so it goes.
        level.setBlock(base.above(), Blocks.BEACON.defaultBlockState(), 2);
        level.removeBlockEntity(base.above());
        BlockState detectorState = Blocks.DAYLIGHT_DETECTOR.defaultBlockState();
        level.setBlock(detectorPos, detectorState, 2);
        level.removeBlockEntity(detectorPos);
        AtomicInteger detectorUpdates = new AtomicInteger();

        BeaconBlockEntity beacon = new BeaconBlockEntity(base.above(),
            Blocks.BEACON.defaultBlockState());
        ConduitBlockEntity conduit = new ConduitBlockEntity(conduitPos,
            Blocks.CONDUIT.defaultBlockState());
        DaylightDetectorBlockEntity detector = new DaylightDetectorBlockEntity(detectorPos,
            detectorState);
        beacon.setLevel(level);
        conduit.setLevel(level);
        detector.setLevel(level);
        long start = level.getGameTime();
        helper.onEachTick(() -> {
            long now = level.getGameTime();
            if (now % 2L == 0L) {
                return;
            }
            BeaconBlockEntity.tick(level, base.above(), beacon.getBlockState(), beacon);
            ConduitBlockEntity.serverTick(level, conduitPos, conduit.getBlockState(), conduit);
            BlockState wrong = wrongPower(level, detectorPos);
            level.setBlock(detectorPos, wrong, 2);
            tickDetector(level, detectorPos, wrong, detector);
            if (level.getBlockState(detectorPos) != wrong) {
                detectorUpdates.incrementAndGet();
            }
            if (now - start < TEST_TICKS) {
                return;
            }
            int levels = beacon.saveWithoutMetadata(level.registryAccess()).getInt("Levels");
            for (BlockPos pos : BlockPos.betweenClosed(base.offset(-3, -3, -3),
                base.offset(8, 4, 9))) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            }
            helper.assertTrue(levels == 1, "the beacon never looked at its base: " + levels);
            helper.assertTrue(conduit.isActive(), "the conduit never looked at its frame");
            assertTurns(helper, 20, detectorUpdates.get(), "daylight detector updates");
            helper.succeed();
        });
    }

    // None of these is placed, so that nothing else ticks them.
    public static void trialSpawnersAndVaultsTakeMissedTurns(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(BlockPos.ZERO).above(4);
        AtomicInteger detections = new AtomicInteger();
        TrialSpawnerBlockEntity waiting = trialSpawner(level, pos,
            TrialSpawnerState.WAITING_FOR_PLAYERS, 0, 0L);
        waiting.getTrialSpawner().setPlayerDetector(detector(detections::incrementAndGet));
        int players = 20;
        // The turns are counted from the start of the cooldown, which falls on an even tick.
        long evenTick = level.getGameTime() & ~1L;
        TrialSpawnerBlockEntity ejecting = trialSpawner(level, pos,
            TrialSpawnerState.EJECTING_REWARD, players,
            evenTick + waiting.getTrialSpawner().getTargetCooldownLength());
        VaultBlockEntity vault = new VaultBlockEntity(pos,
            Blocks.VAULT.defaultBlockState().setValue(VaultBlock.STATE, VaultState.ACTIVE));
        vault.setLevel(level);
        AtomicInteger cycles = new AtomicInteger();
        long start = level.getGameTime();
        helper.onEachTick(() -> {
            long now = level.getGameTime();
            // A spawner looks for players at a time offset by its position.
            if ((pos.asLong() + now) % 2L != 0L) {
                waiting.getTrialSpawner().tickServer(level, pos, false);
            }
            if (now % 2L == 0L) {
                return;
            }
            ejecting.getTrialSpawner().tickServer(level, pos, false);
            if (showsAnotherItem(level, vault)) {
                cycles.incrementAndGet();
            }
            if (now - start >= TEST_TICKS) {
                assertTurns(helper, 20, detections.get(), "searches for players");
                assertTurns(helper, 30, players - registeredPlayers(level, ejecting), "rewards");
                assertTurns(helper, 20, cycles.get(), "display items");
                helper.succeed();
            }
        });
    }

    // A spawner that ticks in every game tick misses no turn, and a state that did not ask for one
    // must not make it look so.
    public static void trialSpawnerKeepsItsTurnsAcrossStates(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(BlockPos.ZERO).above(4);
        List<Long> offTurn = new ArrayList<>();
        AtomicInteger detections = new AtomicInteger();
        TrialSpawnerBlockEntity spawner = trialSpawner(level, pos,
            TrialSpawnerState.WAITING_FOR_PLAYERS, 0, Long.MAX_VALUE / 2L);
        spawner.getTrialSpawner().setPlayerDetector(detector(() -> {
            detections.incrementAndGet();
            long late = Math.floorMod(pos.asLong() + level.getGameTime(), 20L);
            if (late != 0L) {
                offTurn.add(late);
            }
        }));
        long start = level.getGameTime();
        helper.onEachTick(() -> {
            long ticks = level.getGameTime() - start;
            // Waits for the cooldown in between, which asks for no turn.
            spawner.setBlockState(inState(ticks / 33L % 2L == 0L
                ? TrialSpawnerState.WAITING_FOR_PLAYERS
                : TrialSpawnerState.WAITING_FOR_REWARD_EJECTION));
            spawner.getTrialSpawner().tickServer(level, pos, false);
            if (ticks >= TEST_TICKS) {
                helper.assertTrue(detections.get() > 0, "it never looked for players");
                helper.assertTrue(offTurn.isEmpty(),
                    "it looked for players this many ticks after a turn: " + offTurn);
                helper.succeed();
            }
        });
    }

    // A late turn is still only one.
    private static void assertTurns(GameTestHelper helper, int period, int turns, String what) {
        long expected = TEST_TICKS / period;
        helper.assertTrue(turns >= expected - 1L && turns <= expected + 1L,
            turns + " " + what + " in " + TEST_TICKS + " ticks, not about " + expected);
    }

    private static PlayerDetector detector(Runnable onSearch) {
        return (level, selector, pos, range, sight) -> {
            onSearch.run();
            return List.of();
        };
    }

    private static TrialSpawnerBlockEntity trialSpawner(ServerLevel level, BlockPos pos,
                                                        TrialSpawnerState state, int players,
                                                        long cooldownEndsAt) {
        TrialSpawnerBlockEntity spawner = new TrialSpawnerBlockEntity(pos, inState(state));
        ListTag registered = new ListTag();
        for (int i = 0; i < players; i++) {
            registered.add(NbtUtils.createUUID(UUID.randomUUID()));
        }
        CompoundTag tag = new CompoundTag();
        tag.put("registered_players", registered);
        tag.putLong("cooldown_ends_at", cooldownEndsAt);
        tag.putString("ejecting_loot_table", BuiltInLootTables.EMPTY.location().toString());
        spawner.loadWithComponents(tag, level.registryAccess());
        spawner.setLevel(level);
        spawner.setEntityId(EntityType.ZOMBIE, level.getRandom());
        spawner.getTrialSpawner().overridePeacefulAndMobSpawnRule();
        return spawner;
    }

    private static BlockState inState(TrialSpawnerState state) {
        return Blocks.TRIAL_SPAWNER.defaultBlockState().setValue(TrialSpawnerBlock.STATE, state);
    }

    private static int registeredPlayers(ServerLevel level, TrialSpawnerBlockEntity spawner) {
        return spawner.saveWithoutMetadata(level.registryAccess())
            .getList("registered_players", Tag.TAG_INT_ARRAY).size();
    }

    // Ticks the vault with a player beside it, without whom it would close.
    private static boolean showsAnotherItem(ServerLevel level, VaultBlockEntity vault) {
        List<UUID> player = List.of(new UUID(0L, 1L));
        VaultConfig config = new VaultConfig(BuiltInLootTables.TRIAL_CHAMBERS_REWARD, 4.0, 4.5,
            new ItemStack(Items.TRIAL_KEY), Optional.empty(),
            (where, selector, pos, range, sight) -> player,
            PlayerDetector.EntitySelector.SELECT_FROM_LEVEL);
        vault.getSharedData().setDisplayItem(new ItemStack(Items.BARRIER));
        VaultBlockEntity.Server.tick(level, vault.getBlockPos(), vault.getBlockState(), config,
            vault.getServerData(), vault.getSharedData());
        return !vault.getSharedData().getDisplayItem().is(Items.BARRIER);
    }

    // A power the detector's next update will not choose.
    private static BlockState wrongPower(ServerLevel level, BlockPos pos) {
        BlockState state = Blocks.DAYLIGHT_DETECTOR.defaultBlockState();
        int light = level.getBrightness(LightLayer.SKY, pos);
        var power = DaylightDetectorBlock.POWER;
        // Without sky light it chooses 0, and otherwise at most the light level.
        return state.setValue(power, light < 15 ? 15 : 1);
    }

    private static <T extends BlockEntity> void tickDetector(
        ServerLevel level, BlockPos pos, BlockState state, T detector) {
        @SuppressWarnings("unchecked")
        BlockEntityType<T> type = (BlockEntityType<T>) detector.getType();
        state.getTicker(level, type).tick(level, pos, state, detector);
    }

    private static void buildConduitFrame(ServerLevel level, BlockPos centre) {
        for (BlockPos pos : BlockPos.betweenClosed(centre.offset(-2, -2, -2),
            centre.offset(2, 2, 2))) {
            int x = Math.abs(pos.getX() - centre.getX());
            int y = Math.abs(pos.getY() - centre.getY());
            int z = Math.abs(pos.getZ() - centre.getZ());
            boolean inner = x <= 1 && y <= 1 && z <= 1;
            boolean frame = !inner && (x == 0 || y == 0 || z == 0);
            if (inner || frame) {
                level.setBlock(pos, inner ? Blocks.WATER.defaultBlockState()
                    : Blocks.PRISMARINE.defaultBlockState(), 2);
            }
        }
    }
}
