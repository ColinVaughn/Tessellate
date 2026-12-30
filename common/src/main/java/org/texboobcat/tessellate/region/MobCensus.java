package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LocalMobCapCalculator;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.chunk.LevelChunk;
import org.texboobcat.tessellate.mixin.NaturalSpawnerSpawnStateInvoker;
import org.texboobcat.tessellate.mixin.PotentialCalculatorAccessor;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongFunction;

/**
 * Vanilla's mob count for natural spawning, which reads every entity. Vanilla's own code counts
 * parts of the entities in parallel, and the results are added up.
 */
public final class MobCensus {

    /** Calls {@code NaturalSpawner.createState}. */
    @FunctionalInterface
    public interface Counter {
        NaturalSpawner.SpawnState count(Iterable<Entity> entities,
            NaturalSpawner.ChunkGetter chunks, LocalMobCapCalculator caps);
    }

    // Workers must not look up the players near a chunk, so the main thread adds these up later.
    private static final class NotCounting extends LocalMobCapCalculator {
        private NotCounting(ChunkMap chunkMap) {
            super(chunkMap);
        }

        @Override
        public void addMob(ChunkPos pos, MobCategory category) {
        }
    }

    private static final class Part implements Runnable {
        private final List<Entity> entities;
        private final SpawnCount count;
        private final Counter counter;
        private final LocalMobCapCalculator notCounting;
        private NaturalSpawner.SpawnState state;

        private Part(List<Entity> entities, SpawnCount count, Counter counter,
                     LocalMobCapCalculator notCounting) {
            this.entities = entities;
            this.count = count;
            this.counter = counter;
            this.notCounting = notCounting;
        }

        @Override
        public void run() {
            this.state = this.counter.count(this.count.watch(this.entities), this.count,
                this.notCounting);
        }
    }

    // The mob count near each player. The parallel spawner has its own, so this is only added up
    // when something asks for it.
    private static final class Caps extends LocalMobCapCalculator {
        @Nullable private List<Part> parts;
        private final List<ChunkPos> laterChunks = new ArrayList<>();
        private final List<MobCategory> laterCategories = new ArrayList<>();

        private Caps(ChunkMap chunkMap, List<Part> parts) {
            super(chunkMap);
            this.parts = parts;
        }

        @Override
        public synchronized void addMob(ChunkPos pos, MobCategory category) {
            if (this.parts == null) {
                super.addMob(pos, category);
            } else {
                this.laterChunks.add(pos);
                this.laterCategories.add(category);
            }
        }

        @Override
        public synchronized boolean canSpawn(MobCategory category, ChunkPos pos) {
            List<Part> noted = this.parts;
            if (noted != null) {
                this.parts = null;
                for (Part part : noted) {
                    part.count.addMobsTo(this);
                }
                for (int i = 0; i < this.laterChunks.size(); i++) {
                    super.addMob(this.laterChunks.get(i), this.laterCategories.get(i));
                }
            }
            return super.canSpawn(category, pos);
        }
    }

    private final Counter counter;
    private final ChunkMap chunkMap;
    private final LocalMobCapCalculator notCounting;
    private final List<Part> parts = new ArrayList<>();

    /** {@code players} is null if the parallel spawner will not run. */
    public MobCensus(List<List<Entity>> entities, Counter counter, ChunkMap chunkMap,
                     LongFunction<LevelChunk> chunks,
                     @Nullable ParallelNaturalSpawner.Players players) {
        this.counter = counter;
        this.chunkMap = chunkMap;
        this.notCounting = new NotCounting(chunkMap);
        for (List<Entity> some : entities) {
            this.parts.add(new Part(some,
                new SpawnCount(chunks, players == null ? null : players.newTally()),
                counter, this.notCounting));
        }
    }

    public List<Runnable> parts() {
        return List.copyOf(this.parts);
    }

    /** Main thread only, after the parts ran. */
    @SuppressWarnings("unchecked")
    public NaturalSpawner.SpawnState result() {
        NaturalSpawner.SpawnState all = this.counter.count(List.of(), (pos, consumer) -> { },
            new Caps(this.chunkMap, List.copyOf(this.parts)));
        NaturalSpawnerSpawnStateInvoker inside = (NaturalSpawnerSpawnStateInvoker) all;
        Object2IntOpenHashMap<MobCategory> counts = inside.tessellate$counts();
        List<Object> charges = (List<Object>) ((PotentialCalculatorAccessor)
            inside.tessellate$potential()).tessellate$charges();
        for (Part part : this.parts) {
            for (Object2IntMap.Entry<MobCategory> entry
                : part.state.getMobCategoryCounts().object2IntEntrySet()) {
                counts.addTo(entry.getKey(), entry.getIntValue());
            }
            charges.addAll(((PotentialCalculatorAccessor) ((NaturalSpawnerSpawnStateInvoker)
                part.state).tessellate$potential()).tessellate$charges());
        }
        return all;
    }

    /** False if a mod made vanilla count entities that the parts missed. */
    public boolean isComplete() {
        for (Part part : this.parts) {
            if (!part.count.isComplete(part.state.getMobCategoryCounts().values())) {
                return false;
            }
        }
        return true;
    }

    List<ParallelNaturalSpawner.Tally> tallies() {
        List<ParallelNaturalSpawner.Tally> tallies = new ArrayList<>(this.parts.size());
        for (Part part : this.parts) {
            if (part.count.tally() != null) {
                tallies.add(part.count.tally());
            }
        }
        return tallies;
    }
}
