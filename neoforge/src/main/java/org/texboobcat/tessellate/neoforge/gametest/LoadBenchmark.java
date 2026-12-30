package org.texboobcat.tessellate.neoforge.gametest;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.PhaseStats;
import org.texboobcat.tessellate.region.RegionTracker;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Stream;

// Simulates players in villages, crowded farms and storage rooms, and one who explores. Run with
// ./gradlew :neoforge:runBenchmark in a new world. Writes benchmark.txt to the run directory.
public final class LoadBenchmark {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String PROPERTY = "tessellate.benchmark";
    private static final int DISTANCE = 1600;
    private static final int HALF = 24;
    private static final BlockPos AWAY = new BlockPos(4000, 0, 4000);

    private enum Kind { VILLAGE, CROWDED_FARM, STORAGE, EXPLORER }

    private static final List<Kind> SITES = List.of(Kind.VILLAGE, Kind.CROWDED_FARM, Kind.STORAGE,
        Kind.EXPLORER, Kind.VILLAGE, Kind.CROWDED_FARM, Kind.STORAGE, Kind.STORAGE);

    private final Random random = new Random(11);
    private final List<Site> sites = new ArrayList<>();
    private final List<Long> tickNanos = new ArrayList<>();
    private jdk.jfr.Recording recording;
    private long tickStart;
    private long readyAt;
    private long measuredFrom;
    private boolean done;

    private LoadBenchmark() {
    }

    public static void registerIfAsked() {
        if (Boolean.getBoolean(PROPERTY)) {
            LoadBenchmark benchmark = new LoadBenchmark();
            NeoForge.EVENT_BUS.addListener(benchmark::start);
            NeoForge.EVENT_BUS.addListener((ServerTickEvent.Pre event) ->
                benchmark.beginTick());
            NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post event) ->
                benchmark.endTick(event.getServer()));
            // Leftover startup threads would keep the process alive. Exiting on the server thread
            // would deadlock with the game's shutdown hook.
            NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) ->
                new Thread(() -> System.exit(0), "tessellate-benchmark-exit").start());
        }
    }

    private static int setting(String name, int fallback) {
        return Integer.getInteger(PROPERTY + "." + name, fallback);
    }

    // Above the size of the list, sites repeat, which shows the cost per region and player.
    private static int siteCount() {
        return setting("sites", SITES.size());
    }

    private static final class Site {
        private final Kind kind;
        private final BlockPos center;
        private final BenchmarkPlayer player;
        private final List<Entity> residents = new ArrayList<>();
        private final Map<Entity, Integer> ticksBefore = new IdentityHashMap<>();

        private Site(Kind kind, BlockPos center, BenchmarkPlayer player) {
            this.kind = kind;
            this.center = center;
            this.player = player;
        }

        private void beginMeasuring() {
            this.residents.removeIf(Entity::isRemoved);
            this.residents.forEach(entity -> this.ticksBefore.put(entity, entity.tickCount));
        }

        private long alive() {
            return this.residents.stream().filter(entity -> !entity.isRemoved()).count();
        }

        private double ticksPerSecond(double seconds) {
            return this.residents.stream().filter(entity -> !entity.isRemoved())
                .mapToInt(entity -> entity.tickCount - this.ticksBefore.get(entity))
                .average().orElse(0.0) / seconds;
        }
    }

    private void start(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        ServerLevel level = server.overworld();
        if (level.getGameTime() > 100L) {
            LOGGER.error("tessellate benchmark: this world has been used. Delete it and run again");
            this.done = true;
            server.halt(false);
            return;
        }
        level.setDayTime(14_000L);
        // Cramming would kill a random number of animals and change the load between runs.
        level.getGameRules().getRule(GameRules.RULE_MAX_ENTITY_CRAMMING).set(0, server);
        // Animals that unload come back as new objects, which the results would miss.
        for (int i = 0; i < siteCount(); i++) {
            chunksOf(i).forEach(chunk -> level.setChunkForced(chunk.x, chunk.z, true));
        }
    }

    private static ChunkPos middleOf(int number) {
        return new ChunkPos(AWAY.offset(number % 3 * DISTANCE, 0, number / 3 * DISTANCE));
    }

    private static Stream<ChunkPos> chunksOf(int number) {
        return ChunkPos.rangeClosed(middleOf(number), 3);
    }

    // Waiting for the chunks here would trip the server watchdog.
    private void buildNext(ServerLevel level) {
        int number = this.sites.size();
        if (!chunksOf(number).allMatch(chunk -> level.hasChunk(chunk.x, chunk.z))) {
            return;
        }
        build(level, SITES.get(number % SITES.size()), number);
        if (this.sites.size() == siteCount()) {
            this.readyAt = System.nanoTime();
        }
    }

    private void build(ServerLevel level, Kind kind, int number) {
        BlockPos center = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
            middleOf(number).getMiddleBlockPosition(0));
        Site site = new Site(kind, center, BenchmarkPlayer.join(level,
            new GameProfile(new UUID(0L, number + 1L), "Bench" + number), center.above(3)));
        this.sites.add(site);
        switch (kind) {
            case VILLAGE -> buildVillage(level, site);
            case CROWDED_FARM -> buildFarm(level, site);
            case STORAGE -> buildStorage(level, site);
            case EXPLORER -> { }
        }
    }

    private static void put(ServerLevel level, BlockPos pos, BlockState state) {
        level.setBlock(pos, state, Block.UPDATE_ALL);
    }

    private static void clearGround(ServerLevel level, BlockPos center) {
        for (int x = -HALF; x <= HALF; x++) {
            for (int z = -HALF; z <= HALF; z++) {
                put(level, center.offset(x, -1, z), Blocks.GRASS_BLOCK.defaultBlockState());
                for (int y = 0; y < 8; y++) {
                    level.setBlock(center.offset(x, y, z), Blocks.AIR.defaultBlockState(),
                        Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    private void buildVillage(ServerLevel level, Site site) {
        clearGround(level, site.center);
        List<Block> jobs = List.of(Blocks.COMPOSTER, Blocks.LECTERN, Blocks.SMITHING_TABLE,
            Blocks.BARREL);
        put(level, site.center, Blocks.BELL.defaultBlockState());
        for (int i = 0; i < 24; i++) {
            BlockPos house = site.center.offset(-20 + i % 6 * 7, 0, -20 + i / 6 * 6);
            BlockState bed = Blocks.RED_BED.defaultBlockState()
                .setValue(BedBlock.FACING, Direction.SOUTH);
            put(level, house, bed.setValue(BedBlock.PART, BedPart.FOOT));
            put(level, house.south(), bed.setValue(BedBlock.PART, BedPart.HEAD));
            put(level, house.east(2), jobs.get(i % jobs.size()).defaultBlockState());
            for (int x = -1; x <= 3; x++) {
                put(level, house.offset(x, 0, 2), Blocks.OAK_PLANKS.defaultBlockState());
                put(level, house.offset(x, 1, 2), Blocks.OAK_PLANKS.defaultBlockState());
            }
        }
        plantCrops(level, site.center.offset(-20, 0, 8));
        spawn(level, site, EntityType.VILLAGER, 24, 18);
        spawn(level, site, EntityType.IRON_GOLEM, 2, 10);
        spawn(level, site, EntityType.CAT, 5, 18);
        spawn(level, site, EntityType.CHICKEN, 20, 18);
    }

    private void plantCrops(ServerLevel level, BlockPos corner) {
        for (int x = 0; x < 18; x++) {
            for (int z = 0; z < 9; z++) {
                BlockPos soil = corner.offset(x, -1, z);
                if (x % 9 == 4 && z == 4) {
                    put(level, soil, Blocks.WATER.defaultBlockState());
                    continue;
                }
                put(level, soil, Blocks.FARMLAND.defaultBlockState()
                    .setValue(FarmBlock.MOISTURE, FarmBlock.MAX_MOISTURE));
                put(level, soil.above(), Blocks.WHEAT.defaultBlockState()
                    .setValue(CropBlock.AGE, this.random.nextInt(CropBlock.MAX_AGE)));
            }
        }
    }

    private void buildFarm(ServerLevel level, Site site) {
        clearGround(level, site.center);
        for (int i = -16; i <= 16; i++) {
            for (int line = -16; line <= 16; line += 16) {
                fence(level, site.center.offset(i, 0, line));
                fence(level, site.center.offset(line, 0, i));
            }
        }
        int animals = setting("animals", 700);
        List<EntityType<? extends Mob>> kinds = List.of(EntityType.COW, EntityType.SHEEP,
            EntityType.CHICKEN, EntityType.PIG);
        for (int i = 0; i < animals; i++) {
            BlockPos pen = site.center.offset(i % 2 == 0 ? -8 : 8, 0, i / 2 % 2 == 0 ? -8 : 8);
            spawn(level, site, kinds.get(i % kinds.size()), pen, 6);
        }
        buildHopperLine(level, site.center.offset(-20, 0, 20), 30);
    }

    private static void fence(ServerLevel level, BlockPos pos) {
        put(level, pos, Blocks.COBBLESTONE.defaultBlockState());
        put(level, pos.above(), Blocks.OAK_FENCE.defaultBlockState());
    }

    private void buildStorage(ServerLevel level, Site site) {
        clearGround(level, site.center);
        for (int row = 0; row < 4; row++) {
            buildHopperLine(level, site.center.offset(-20, 0, -20 + row * 4), 40);
        }
        for (int i = 0; i < 16; i++) {
            BlockPos furnace = site.center.offset(-20 + i, 0, 0);
            put(level, furnace, Blocks.FURNACE.defaultBlockState());
            if (level.getBlockEntity(furnace) instanceof AbstractFurnaceBlockEntity smelter) {
                smelter.setItem(0, new ItemStack(Items.RAW_IRON, 64));
                smelter.setItem(1, new ItemStack(Items.COAL, 64));
            }
        }
        for (int i = 0; i < 4; i++) {
            BlockPos clock = site.center.offset(5 + i * 3, 0, 8);
            put(level, clock, Blocks.OBSERVER.defaultBlockState()
                .setValue(ObserverBlock.FACING, Direction.UP));
            put(level, clock.above(), Blocks.OBSERVER.defaultBlockState()
                .setValue(ObserverBlock.FACING, Direction.DOWN));
            put(level, clock.below(), Blocks.REDSTONE_LAMP.defaultBlockState());
        }
        spawn(level, site, EntityType.COW, 12, 14);
        spawn(level, site, EntityType.HORSE, 3, 14);
        spawn(level, site, EntityType.WOLF, 3, 14);
    }

    private void buildHopperLine(ServerLevel level, BlockPos start, int length) {
        for (int i = 0; i < length; i++) {
            BlockPos hopper = start.east(i).above();
            put(level, hopper.below(), Blocks.BARREL.defaultBlockState());
            put(level, hopper, Blocks.HOPPER.defaultBlockState());
            put(level, hopper.above(), Blocks.BARREL.defaultBlockState());
            if (level.getBlockEntity(hopper.above()) instanceof BaseContainerBlockEntity chest) {
                for (int slot = 0; slot < chest.getContainerSize(); slot++) {
                    chest.setItem(slot, new ItemStack(BuiltInRegistries.ITEM.byId(
                        1 + this.random.nextInt(600)), 1).copyWithCount(16));
                }
            }
        }
    }

    private void spawn(ServerLevel level, Site site, EntityType<? extends Mob> type, int count,
                       int spread) {
        for (int i = 0; i < count; i++) {
            spawn(level, site, type, site.center, spread);
        }
    }

    private void spawn(ServerLevel level, Site site, EntityType<? extends Mob> type,
                       BlockPos around, int spread) {
        Mob mob = type.create(level);
        if (mob == null) {
            return;
        }
        mob.setPos(around.getX() + 0.5 + this.random.nextInt(2 * spread + 1) - spread,
            around.getY(), around.getZ() + 0.5 + this.random.nextInt(2 * spread + 1) - spread);
        mob.finalizeSpawn(level, level.getCurrentDifficultyAt(around), MobSpawnType.COMMAND, null);
        mob.setPersistenceRequired();
        level.addFreshEntity(mob);
        site.residents.add(mob);
    }

    private void beginTick() {
        this.tickStart = System.nanoTime();
        for (Site site : this.sites) {
            if (site.kind == Kind.EXPLORER) {
                site.player.fly(this.tickStart);
            } else {
                site.player.walkAround(site.center, this.tickStart);
            }
        }
    }

    private void endTick(MinecraftServer server) {
        long now = System.nanoTime();
        if (this.done) {
            return;
        }
        if (this.readyAt == 0L) {
            buildNext(server.overworld());
            return;
        }
        if (this.measuredFrom == 0L) {
            if (now - this.readyAt > seconds("warmup", 25)) {
                beginMeasuring();
            }
            return;
        }
        this.tickNanos.add(now - this.tickStart);
        if (now - this.measuredFrom > seconds("seconds", 30)) {
            this.done = true;
            finish((now - this.measuredFrom) / 1e9);
            server.halt(false);
        }
    }

    private static long seconds(String name, int fallback) {
        return Duration.ofSeconds(setting(name, fallback)).toNanos();
    }

    private void beginMeasuring() {
        RegionTracker.quiesceAndDrain();
        PhaseStats.reset();
        this.sites.forEach(Site::beginMeasuring);
        if (Boolean.getBoolean(PROPERTY + ".jfr")) {
            try {
                this.recording = new jdk.jfr.Recording(
                    jdk.jfr.Configuration.getConfiguration("profile"));
                this.recording.enable("jdk.JavaMonitorEnter").withThreshold(Duration.ofNanos(20_000L));
                this.recording.start();
            } catch (IOException | java.text.ParseException failure) {
                LOGGER.error("tessellate benchmark: no recording", failure);
            }
        }
        this.measuredFrom = System.nanoTime();
    }

    private void finish(double seconds) {
        RegionTracker.quiesceAndDrain();
        List<String> lines = report(seconds);
        lines.forEach(line -> LOGGER.info("tessellate benchmark: {}", line));
        try {
            Files.write(Path.of("benchmark.txt"), lines);
            if (this.recording != null) {
                this.recording.stop();
                this.recording.dump(Path.of("benchmark.jfr"));
            }
        } catch (IOException failure) {
            LOGGER.error("tessellate benchmark: could not write the results", failure);
        }
    }

    private List<String> report(double seconds) {
        Collections.sort(this.tickNanos);
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT, "regions %s, throttling %s, parallel %s %s",
            Config.regionsEnabled, Config.adaptiveThrottling, RegionTracker.parallelAllowed(),
            RegionTracker.degradeReason()));
        lines.add(String.format(Locale.ROOT,
            "server %.1f TPS, tick ms p50 %.1f p95 %.1f p99 %.1f max %.1f",
            this.tickNanos.size() / seconds, tickMillis(0.5), tickMillis(0.95), tickMillis(0.99),
            tickMillis(1.0)));
        for (Site site : this.sites) {
            lines.add(site.kind == Kind.EXPLORER
                ? String.format(Locale.ROOT, "%-13s packets %d", site.kind, site.player.packets())
                : String.format(Locale.ROOT, "%-13s %.1f TPS, %d of %d alive, packets %d",
                    site.kind, site.ticksPerSecond(seconds), site.alive(), site.residents.size(),
                    site.player.packets()));
        }
        for (PhaseStats.Snapshot phase : PhaseStats.snapshots()) {
            lines.add(String.format(Locale.ROOT, "%-24s workers %8.0f ms, main thread %8.0f ms",
                phase.phase(), phase.workerNanos() / 1e6, phase.mainNanos() / 1e6));
        }
        return lines;
    }

    private double tickMillis(double share) {
        return this.tickNanos.get((int) (share * (this.tickNanos.size() - 1))) / 1e6;
    }
}
